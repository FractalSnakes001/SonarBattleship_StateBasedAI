package battleship.players;

import battleship.belief.BeliefState;
import battleship.belief.Result;
import battleship.engine.Action;
import battleship.engine.Config;
import battleship.engine.GameView;
import battleship.engine.Placement;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**

 *
 * Attaque = recherche AND-OR en profondeur limitée sur les états de croyance, avec approfondissement itératif
 * sous un budget de temps.
 *  - Nœud OR  : un état de croyance dans lequel je choisis une attaque -> MAX sur les attaques.
 *  - Nœud AND : les percepts d'une attaque (RESULT)                    -> ESPÉRANCE sur les percepts, pondérée
 *               par leurs probabilités. Le percept n'est pas choisi par un adversaire : il est déterminé par une
 *               grille cachée tirée parmi des états équiprobables, donc ce nœud se comporte comme un nœud
 *               aléatoire (expectiminimax, cours 10 bis).
 *  - Entre deux de mes attaques, l'adversaire peut déplacer un bateau : PREDICT est appliqué à chaque état de
 *    croyance de l'arbre.
 *  - Feuilles : points gagnés moins l'incertitude restante, voir value().
 *  - Les attaques de valeur égale sont départagées par leur valeur à 1 coup (une victoire immédiate vaut mieux
 *    qu'une victoire retardée).
 *  - Anti-boucle : PREDICT peut ramener l'état de croyance à un état déjà rencontré ; une attaque déjà jouée
 *    depuis cet état de croyance exact n'est pas rejouée (élagage des états répétés, cours 8).
 */
public final class AI {

    // ------------------------------------------------------------------ paramètre d'évaluation

    /**
     * Évaluation = score - log2(nombre d'états) / GAMMA.
     * GAMMA est le nombre de bits d'information qui valent un point : avec GAMMA = 4, apprendre 4 bits (diviser
     * par 16 le nombre de grilles adverses possibles) vaut autant qu'un point.
     * À comparer avec d'autres valeurs (2, 8...) grâce à Arena.
     */
    private static final double GAMMA = 4.0;

    // ------------------------------------------------------------------ paramètres d'efficacité (hors évaluation)

    /** Budget de réflexion pour une action. La limite imposée par le projet est de 5 s. */
    private static final long BUDGET_NS = 2_000_000_000L;
    /** Profondeur maximale de la recherche (nombre d'attaques simulées à la suite). */
    private static final int MAX_DEPTH = 3;
    /** Attaques développées plus en profondeur : à la racine / dans l'arbre (les meilleures selon la valeur à 1 coup). */
    private static final int BEAM_ROOT = 8, BEAM_INNER = 4;
    /** Les percepts moins probables que ce seuil ne sont pas développés : ils sont évalués directement. */
    private static final double P_MIN = 0.01;
    /** Au-dessus de ce nombre d'états, seules quelques attaques présélectionnées sont examinées (tout calculer serait trop lent). */
    private static final double HUGE_STATES = 1e6;
    /** Nombre de tirs et de sonars conservés quand l'état de croyance est énorme. */
    private static final int PREFILTER = 6;
    /** Au-dessus de ce nombre d'états, pas de recherche plus profonde qu'un coup (à calibrer avec Arena -csv). */
    private static final double DEEP_STATES = 2e5;

    // ------------------------------------------------------------------ état

    private final Random rnd = new Random();
    /** Score maximal, calculé à partir des règles (Config) au premier appel de findNextMove. */
    private double sMax = -1;
    /** Instant limite (en ns) de l'action en cours. */
    private long deadline;
    /** Table de transposition : memo.get(d) associe à un état de croyance sa valeur OR avec d attaques restantes. */
    private final List<Map<BeliefState, Double>> memo = new ArrayList<>();
    /** Anti-boucle : attaques déjà jouées depuis chaque (petit) état de croyance rencontré pendant la partie. */
    private final Map<BeliefState, Set<String>> played = new HashMap<>();

    /** Exception interne levée quand le budget de temps est épuisé. */
    private static final class TimeUp extends RuntimeException {
        private static final long serialVersionUID = 1L;
        TimeUp() { super(null, null, false, false); }
    }

    // ------------------------------------------------------------------ placement (étape 2, plus tard)

    /** Placement initial des bateaux : pour l'instant, au hasard. */
    public Placement placeBoats(Config cfg, Random rnd) {
        return Placement.random(cfg, rnd);
    }

    // ------------------------------------------------------------------ point d'entrée

    /** Choisit la prochaine action : une attaque, sans déplacement caché pour l'instant. */
    public Action findNextMove(GameView view, BeliefState beliefState, BeliefState opponentBeliefState) {
        deadline = System.nanoTime() + BUDGET_NS;   // première ligne : tout ce qui suit est dans le budget
        if (sMax < 0) sMax = maxScore(view.config);
        try {
            Action a = searchAttack(beliefState);
            remember(beliefState, a);
            return a;
        } catch (RuntimeException e) {
            return fallbackAttack(beliefState);
        }
    }

    // ------------------------------------------------------------------ étape 1 : attaque

    /** Recherche AND-OR avec approfondissement itératif ; renvoie la meilleure attaque trouvée dans le budget. */
    private Action searchAttack(BeliefState b) {
        if (b.getNbrOfStates() <= 0) return fallbackAttack(b);
        List<Action> cand = withoutRepeats(b, candidates(b));

        // ---- profondeur 1 : tous les candidats, avec le RESULT rapide
        double[] v = new double[cand.size()];
        Arrays.fill(v, Double.NEGATIVE_INFINITY);
        int best = -1;
        try {
            for (int i = 0; i < cand.size(); i++) {
                checkTime();
                v[i] = fastValue(b, cand.get(i));
                if (best < 0 || v[i] > v[best]) best = i;
            }
        } catch (TimeUp e) {
            // on garde ce qui a déjà été évalué
        }
        if (best < 0) return fallbackAttack(b);
        Action bestAction = cand.get(best);

        // ---- recherches plus profondes (approfondissement itératif), seulement si l'état de croyance est assez petit
        if (b.getNbrOfStates() <= DEEP_STATES) {
            Integer[] order = order(v, v);
            for (int depth = 2; depth <= MAX_DEPTH; depth++) {
                memo.clear();
                try {
                    double[] vd = new double[cand.size()];
                    Arrays.fill(vd, Double.NEGATIVE_INFINITY);
                    int bestIdx = -1;
                    int k = Math.min(BEAM_ROOT, cand.size());
                    for (int r = 0; r < k; r++) {
                        int i = order[r];
                        checkTime();
                        vd[i] = attackValue(b, cand.get(i), depth);
                        if (bestIdx < 0 || better(vd[i], v[i], vd[bestIdx], v[bestIdx])) bestIdx = i;
                    }
                    bestAction = cand.get(bestIdx);      // cette profondeur est terminée : on garde son choix
                    order = order(vd, v);                // ordre d'exploration ; les égalités sont départagées par la valeur à 1 coup
                } catch (TimeUp e) {
                    break;                               // itération incomplète : on garde le choix précédent
                }
            }
        }
        return bestAction;
    }

    /**
     * Nœud OR : valeur de l'état de croyance b (déjà passé par PREDICT) avec `depth` attaques restantes.
     * Les attaques sont classées par leur valeur à 1 coup ; seules les BEAM_INNER meilleures sont développées.
     */
    private double orValue(BeliefState b, int depth) {
        if (b.isWon()) return sMax;                       // victoire : valeur maximale
        if (b.getNbrOfStates() <= 0) return value(b.getScore(), 1, false);
        while (memo.size() <= depth) memo.add(new HashMap<>());
        Double known = memo.get(depth).get(b);
        if (known != null) return known;

        List<Action> attacks = candidates(b);
        double[] v = new double[attacks.size()];
        for (int i = 0; i < v.length; i++) {
            checkTime();
            v[i] = fastValue(b, attacks.get(i));
        }
        double result;
        if (depth <= 1) {
            result = maxOf(v);
        } else {
            Integer[] order = order(v);
            result = Double.NEGATIVE_INFINITY;
            int k = Math.min(BEAM_INNER, v.length);
            for (int r = 0; r < k; r++) {
                checkTime();
                result = Math.max(result, attackValue(b, attacks.get(order[r]), depth));
            }
        }
        memo.get(depth).put(b, result);
        return result;
    }

    /** Nœud AND : espérance, sur les percepts de l'attaque a, de la suite (`depth` attaques restantes, celle-ci comprise). */
    private double attackValue(BeliefState b, Action a, int depth) {
        if (depth <= 1) return fastValue(b, a);
        Result r = b.extendsBeliefState(a);
        double val = 0;
        for (int i = 0; i < r.size(); i++) {
            double p = r.getProbability(i);
            if (r.isWon(i)) { val += p * sMax; continue; }                // victoire : valeur sMax
            if (p < P_MIN) { val += p * leaf(r, i); continue; }           // percept improbable : non développé
            checkTime();
            val += p * orValue(r.getBeliefState(i).predict(), depth - 1);
        }
        return val;
    }

    /** Valeur à 1 coup d'une attaque : évaluation moyenne sur ses percepts (RESULT rapide, sans construire d'états de croyance). */
    private double fastValue(BeliefState b, Action a) {
        Result r = b.extendsBeliefStateFast(a);
        double val = 0;
        for (int i = 0; i < r.size(); i++) val += r.getProbability(i) * leaf(r, i);
        return val;
    }

    // ------------------------------------------------------------------ candidats et anti-boucle

    /**
     * Attaques qui valent la peine d'être examinées. Retirer un tir sur une case déjà touchée est inutile (un bateau
     * touché ne peut plus bouger), donc ces tirs sont écartés. Quand l'état de croyance est énorme, on ne garde que
     * les meilleurs tirs (probabilité de toucher une nouvelle case de bateau) et les meilleurs sonars (somme de ces
     * probabilités sur la zone 3x3).
     */
    private List<Action> candidates(BeliefState b) {
        List<Action> all = b.getAttacks();
        List<Action> ok = new ArrayList<>();
        for (Action a : all) {
            if (a.type == Action.Type.FIRE && b.isHit(a.row, a.col)) continue;
            ok.add(a);
        }
        if (ok.isEmpty()) ok = all;
        if (b.getNbrOfStates() <= HUGE_STATES) return ok;

        double[][] p = b.getIntactBoatProbabilities();
        List<Action> fires = new ArrayList<>(), sonars = new ArrayList<>();
        for (Action a : ok) {
            if (a.type == Action.Type.SONAR) sonars.add(a);
            else fires.add(a);
        }
        fires.sort((x, y) -> Double.compare(p[y.row][y.col], p[x.row][x.col]));
        sonars.sort((x, y) -> Double.compare(windowSum(p, y.row, y.col), windowSum(p, x.row, x.col)));
        List<Action> res = new ArrayList<>();
        res.addAll(sonars.subList(0, Math.min(PREFILTER, sonars.size())));
        res.addAll(fires.subList(0, Math.min(PREFILTER, fires.size())));
        return res;
    }

    /** Somme des probabilités sur la zone 3x3 centrée sur (row, col), bords de la grille exclus. */
    private static double windowSum(double[][] p, int row, int col) {
        double s = 0;
        for (int r = Math.max(0, row - 1); r <= Math.min(p.length - 1, row + 1); r++)
            for (int c = Math.max(0, col - 1); c <= Math.min(p[r].length - 1, col + 1); c++) s += p[r][c];
        return s;
    }

    /** Clé textuelle d'une attaque, pour la mémoriser dans l'anti-boucle. */
    private static String key(Action a) {
        return a.type + ":" + a.row + "," + a.col;
    }

    /**
     * Anti-boucle : si cet état de croyance exact a déjà été rencontré, les attaques déjà jouées depuis cet état
     * sont retirées des candidats (elles n'ont apporté aucun progrès net, puisque PREDICT a ramené l'état de
     * croyance au même point). S'il ne reste rien, la mémoire de cet état est effacée et tous les candidats sont
     * conservés.
     */
    private List<Action> withoutRepeats(BeliefState b, List<Action> cand) {
        if (b.getNbrOfStates() > DEEP_STATES) return cand;
        Set<String> done = played.get(b);
        if (done == null) return cand;
        List<Action> res = new ArrayList<>();
        for (Action a : cand) if (!done.contains(key(a))) res.add(a);
        if (res.isEmpty()) {
            played.remove(b);
            return cand;
        }
        return res;
    }

    /** Mémorise l'attaque jouée depuis cet état de croyance (seulement s'il est assez petit). */
    private void remember(BeliefState b, Action a) {
        if (b.getNbrOfStates() > DEEP_STATES) return;
        played.computeIfAbsent(b, k -> new HashSet<>()).add(key(a));
    }

    // ------------------------------------------------------------------ évaluation

    /** Évaluation du percept i d'un RESULT (fonctionne aussi avec le RESULT rapide : seuls score, états et victoire sont utilisés). */
    private double leaf(Result r, int i) {
        return value(r.getScore(i), r.getNbrOfStates(i), r.isWon(i));
    }

    /**
     * Évaluation d'un état de croyance : points gagnés, moins l'incertitude restante sur la grille adverse.
     *   V = score - log2(N) / GAMMA
     * log2(N) est le nombre de bits encore inconnus sur la grille adverse ; GAMMA bits valent un point.
     * Une victoire (score = sMax, un seul état restant) vaut sMax, la valeur la plus élevée possible.
     */
    private double value(int score, double nStates, boolean won) {
        if (won) return sMax;
        return score - log2(Math.max(nStates, 1)) / GAMMA;
    }

    // ------------------------------------------------------------------ utilitaires

    /** Score maximal atteignable : toutes les cases de bateau touchées et tous les bateaux coulés (plus le bonus du bateau sonar). */
    private static double maxScore(Config cfg) {
        int squares = 0;
        for (int i = 0; i < cfg.boats; i++) squares += cfg.boatLength(i);
        return squares * (cfg.pointsPerHit + cfg.sinkBonusPerSquare) + cfg.sonarBoatBonus;
    }

    /** Attaque de secours : tir sur la case la plus probable, ou au hasard si même cela échoue. */
    private Action fallbackAttack(BeliefState b) {
        try {
            double[][] p = b.getIntactBoatProbabilities();
            int br = 0, bc = 0;
            double bp = -1;
            for (int r = 0; r < p.length; r++)
                for (int c = 0; c < p[r].length; c++)
                    if (p[r][c] > bp) { bp = p[r][c]; br = r; bc = c; }
            return Action.fire(br, bc);
        } catch (RuntimeException e) {
            return Action.fire(rnd.nextInt(7), rnd.nextInt(7));
        }
    }

    /** Interrompt la recherche si le budget de temps est dépassé. */
    private void checkTime() {
        if (System.nanoTime() > deadline) throw new TimeUp();
    }

    /** Arrondit une valeur pour que deux valeurs égales (aux erreurs d'arrondi près) soient comparées comme égales. */
    private static long q(double x) {
        return Math.round(x * 1e9);
    }

    /** Vrai si (valeur va, valeur à 1 coup ta) bat (vb, tb) : la valeur la plus haute gagne ; à égalité, la valeur à 1 coup la plus haute. */
    private static boolean better(double va, double ta, double vb, double tb) {
        if (q(va) != q(vb)) return q(va) > q(vb);
        return q(ta) > q(tb);
    }

    /** Indices triés par valeur décroissante ; les égalités sont triées par valeur de départage décroissante. */
    private static Integer[] order(double[] v, double[] tie) {
        Integer[] idx = new Integer[v.length];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        Arrays.sort(idx, (x, y) -> {
            int c = Long.compare(q(v[y]), q(v[x]));
            return c != 0 ? c : Long.compare(q(tie[y]), q(tie[x]));
        });
        return idx;
    }

    /** Indices triés par valeur décroissante. */
    private static Integer[] order(double[] v) {
        return order(v, v);
    }

    /** Maximum d'un tableau. */
    private static double maxOf(double[] v) {
        double m = Double.NEGATIVE_INFINITY;
        for (double x : v) m = Math.max(m, x);
        return m;
    }

    /** Logarithme en base 2. */
    private static double log2(double x) {
        return Math.log(x) / Math.log(2);
    }
}
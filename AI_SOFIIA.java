package battleship.players;

import battleship.belief.BeliefState;
import battleship.engine.Action;
import battleship.engine.Config;
import battleship.engine.GameView;
import battleship.engine.Placement;
import battleship.belief.Result; // (S) I added this one maybe it's not needed, but I used it(/S)

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import battleship.engine.Board;
import battleship.engine.Ship;


public final class AI {

    /**
     * Number of our own attacks the search looks ahead. 1 = look only at the
     * immediate result of an attack.
     */
    private static final double PROB_CUTOFF = 0.02;
    private static final long TIME_LIMIT_MS = 4000;
    private static final int MAX_DEPTH = 10;

    private static final double W_P = 10.0; // weight of the points
    private static final double W_S = 5.0; // penalty while the enemy sonar is alive
    private static final double W_STATES = 1.0; // weight of the uncertainty

    private static final int BIG_STATE = 100000;
    private static final int K_FIRE = 4; // how many rocket squares we keep
    private static final int K_SONAR = 3; // how many sonar centres we keep

    /** Value of a belief state in which every enemy boat is sunk. */
    private static final double WIN_VALUE = 1_000_000;
    private static final double CACHE_MAX_STATES = 20_000; // only store small belief states
    private static final int CACHE_MAX_ENTRIES = 200_000; // empty the table beyond this size

    private int percepts_pruned = 0;
    private int percepts_seen = 0;
    private long deadline; // the moment when we must stop

    // caches.get(d) is the table for "d attacks left". It survives across turns.
    private final List<Map<BeliefState, Double>> caches = new ArrayList<>();
    private int cacheSize = 0;
    private int cacheHits = 0; // was already stored
    private int cacheMisses = 0; // wasn't stored

    private static final double W_SONAR_BOAT = 1.5;        // our sonar boat counts more
    private static final double MOVE_MARGIN = 0.02;        // only move if it clearly helps
    private static final double PREDICT_MAX_STATES = 300_000;


    // ------------------------------------------------------------------ placement
    // initial random - works very well already
    // public Placement placeBoats(Config cfg, Random rnd) {
    // return Placement.random(cfg, rnd);
    // }

    // place eachboat in a random corner
    public Placement placeBoats(Config cfg, Random rnd) {
        // the 4 corners: 0 = top-left, 1 = top-right, 2 = bottom-left, 3 = bottom-right
        List<Integer> corners = new ArrayList<>(List.of(0, 1, 2, 3));
        Collections.shuffle(corners, rnd); // random assignment of boats to corners

        // battleship, cruiser, destroyer each get one corner, with a random orientation
        List<Placement.Spot> fleet = new ArrayList<>();
        for (int i = 0; i < cfg.fleet.length; i++) {
            fleet.add(cornerSpot(cfg, corners.get(i), cfg.fleet[i], rnd.nextBoolean()));
        }
        // the sonar boat gets the last corner
        Placement.Spot sonar = cornerSpot(cfg, corners.get(cfg.fleet.length), cfg.sonarBoatLength, rnd.nextBoolean());

        Placement p = new Placement(fleet, sonar);
        if (p.check(cfg) == null)
            return p; // null means the placement is valid
        return Placement.random(cfg, rnd); // safety net, should never be needed
    }

    /**
     * A boat of length len that covers the given corner, horizontal or vertical.
     */
    private Placement.Spot cornerSpot(Config cfg, int corner, int len, boolean horizontal) {
        int last = cfg.size - 1;
        boolean top = corner < 2; // corners 0 and 1 are at the top
        boolean left = corner % 2 == 0; // corners 0 and 2 are on the left
        int row = top ? 0 : (horizontal ? last : last - len + 1);
        int col = left ? 0 : (horizontal ? last - len + 1 : last);
        return new Placement.Spot(row, col, horizontal);
    }

    // ------------------------------------------------------------------ main entry
    // point

    /**
     * Step 1 only: the best attack found by the AND-OR search. No silent move is
     * added.
     */
    public Action findNextMove(GameView view, BeliefState b, BeliefState opponent_b) {
        long start = System.nanoTime();
        deadline = start + TIME_LIMIT_MS * 1_000_000L;
        boolean sonarAlive = view.opponentSonarAvailable;

        percepts_pruned = 0;
        percepts_seen = 0;
        cacheHits = 0;
        cacheMisses = 0;

        int max_depth = (b.getNbrOfStates() > BIG_STATE) ? 1 : MAX_DEPTH;
        Action best = topAttacks(b).get(0);
        int depthReached = 0;

        try {
            for (int depth = 1; depth <= max_depth; depth++) {
                Action found = searchRoot(b, depth, sonarAlive);
                if (found != null) {
                    best = found;
                    depthReached = depth;
                }
            }
        } catch (TimeUp e) {

        }
        //Debug print: remove it before handing in.
        // System.out.println("Turn " + view.turn
        // + " | states=" + (long) b.getNbrOfStates()
        // + " | depth reached=" + depthReached
        // + " | time " + (System.nanoTime() - start)/1_000_000 + "ms"
        // + " | percepts pruned " + percepts_pruned + " out of " + percepts_seen
        // + " | chose " + best
        // + " | cache hits " + cacheHits + " / misses " + cacheMisses
        // + " | cache size " + cacheSize);


         if (best == null) best = Action.fire(0, 0);

        return chooseSilentMove(view, best, opponent_b);

    }

    // Root OR node: try every attack, keep the one with the highest AND value while
    // tracking time
    private Action searchRoot(BeliefState b, int depth, boolean sonarAlive) {
        Action best = null;
        double bestValue = Double.NEGATIVE_INFINITY;
        for (Action attack : topAttacks(b)) {
            checkTime();
            double v = andValue(b, attack, depth, sonarAlive);
            if (v > bestValue) {
                bestValue = v;
                best = attack;
            }
        }
        return best;
    }
    // ------------------------------------------------------------------ OR node

    /** Value of belief state b when we still have `depth` attacks to look ahead. */
    private double orValue(BeliefState b, int depth, boolean sonarAlive) {
        if (b.isWon())
            return WIN_VALUE;
        if (depth == 0)
            return evaluate(b.getScore(), b.getNbrOfStates(), sonarAlive);

        // The value now depends on the flag too, so each (depth, flag) pair gets its
        // own table.
        int tableIndex = depth * 2 + (sonarAlive ? 1 : 0);

        boolean cacheable = b.getNbrOfStates() <= CACHE_MAX_STATES;
        if (cacheable) {
            Double known = cacheFor(tableIndex).get(b);
            if (known != null) {
                cacheHits++;
                return known;
            }
            cacheMisses++;
        }

        double best = Double.NEGATIVE_INFINITY;
        for (Action attack : topAttacks(b)) {
            checkTime();
            best = Math.max(best, andValue(b, attack, depth, sonarAlive));
        }

        if (cacheable) {
            if (cacheSize >= CACHE_MAX_ENTRIES) {
                clearCache();
            }
            if (cacheFor(tableIndex).put(b, best) == null) {
                cacheSize++;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ AND node

    /**
     * Expected value of performing `attack` from belief state b with `depth`
     * attacks left (depth >= 1).
     */
    private double andValue(BeliefState b, Action attack, int depth, boolean sonarAlive) {
        checkTime();
        boolean lastLevel = (depth == 1);

        Result r;
        if (lastLevel) {
            r = b.extendsBeliefStateFast(attack);
        } else {
            r = b.extendsBeliefState(attack);
        }

        double expected = 0;
        for (int i = 0; i < r.size(); i++) {
            double p = r.getProbability(i);

            // Did this percept sink the enemy sonar boat? Only worth checking if a boat got
            // sunk at all.
            boolean aliveAfter = sonarAlive;
            if (sonarAlive && r.getNbrOfSunkBoats(i) > b.getNbrOfSunkBoats()
                    && r.getPercept(i).equals("SONAR BOAT SUNK")) {
                aliveAfter = false;
            }

            double v;
            if (r.isWon(i)) {
                v = WIN_VALUE;
            } else if (lastLevel) {
                v = evaluate(r.getScore(i), r.getNbrOfStates(i), aliveAfter);
            } else {
                percepts_seen++;
                if (p <= PROB_CUTOFF) {
                    percepts_pruned++;
                    v = evaluate(r.getScore(i), r.getNbrOfStates(i), aliveAfter);
                } else {
                    v = orValue(r.getBeliefState(i).predict(), depth - 1, aliveAfter);
                }
            }
            expected += p * v;
        }
        return expected;
    }
    // ------------------------------------------------------------------ evaluation
    // of a leaf

    private double evaluate(int score, double nStates, boolean enemySonarAlive) {
        return W_P * score
                - W_S * (enemySonarAlive ? 1 : 0)
                - W_STATES * Math.log(1.0 + nStates);
    }

    /*
     * CUTTING BRANCHING FACTOR: instead of looking through all attacks, we only
     * look at best K_FIRE rocket attacks and K_SONAR sonar attacks
     */
    private List<Action> topAttacks(BeliefState b) {
        List<Action> result = new ArrayList<>();

        // --- Rockets: score of a square = chance that a rocket there hits a new boat
        // part
        double[][] intact = b.getIntactBoatProbabilities();
        double[][] fireScore = new double[7][7]; // our own copy to modify safely
        for (int r = 0; r < 7; r++) {
            for (int c = 0; c < 7; c++) {
                fireScore[r][c] = intact[r][c];
            }
        }

        /*
         * for K_FIRE times, scan the whole grid and choose 1 best action.
         * Action.fire(bestR, bestC) creates a rocket attack and we add
         * it to result. We mark the taken attack space as -1 to indicate that it's
         * taken
         */
        for (int k = 0; k < K_FIRE; k++) {
            int bestR = -1, bestC = -1;
            double bestS = 1e-9; // ignore squares with probability ~0
            for (int r = 0; r < 7; r++) {
                for (int c = 0; c < 7; c++) {
                    if (fireScore[r][c] > bestS) {
                        bestS = fireScore[r][c];
                        bestR = r;
                        bestC = c;
                    }
                }
            }
            if (bestR == -1)
                break; // nothing left worth firing at
            result.add(Action.fire(bestR, bestC));
            fireScore[bestR][bestC] = -1; // mark as taken
        }

        /*
         * We get proba that the square holds any part of the boat, we calculate
         * "usefullness" score with p(1-p)
         * because if p is 0 or 1 - we already know the answer so it's useless to check
         * with sonar. We then loop K_SONAR times
         * over array to get best usefull scores and add them to results
         */
        if (b.isSonarAvailable()) {
            double[][] boat = b.getBoatProbabilities(); // chance that the square holds any part of boat
            double[][] sonarScore = new double[7][7]; // how 'useful' a sonar attack centered on [r][c] will be
            for (int r = 0; r < 7; r++) {
                for (int c = 0; c < 7; c++) {
                    double s = 0;
                    for (int dr = -1; dr <= 1; dr++) { // looping over 3*3 grid (-1, 0, 1)
                        for (int dc = -1; dc <= 1; dc++) {
                            int rr = r + dr, cc = c + dc; // calculate each square position
                            if (rr < 0 || rr > 6 || cc < 0 || cc > 6)
                                continue; // if it's outside the grid - no boat, continue
                            s += boat[rr][cc] * (1.0 - boat[rr][cc]); // usefullness score: p(1-p) (if p is 1 or 0 it's
                                                                      // useless to land there a sonar)
                        }
                    }
                    sonarScore[r][c] = s;
                }
            }
            for (int k = 0; k < K_SONAR; k++) {
                int bestR = -1, bestC = -1;
                double bestS = 1e-9;
                for (int r = 0; r < 7; r++) {
                    for (int c = 0; c < 7; c++) {
                        if (sonarScore[r][c] > bestS) {
                            bestS = sonarScore[r][c];
                            bestR = r;
                            bestC = c;
                        }
                    }
                }
                if (bestR == -1)
                    break;
                result.add(Action.sonar(bestR, bestC));
                sonarScore[bestR][bestC] = -1;
            }
        }

        // Safety (not returning empty lists)
        if (result.isEmpty()) {
            result.add(b.getAttacks().get(0));
        }
        return result;
    }

    private static class TimeUp extends RuntimeException {

    }

    private void checkTime() {
        if (System.nanoTime() > deadline) {
            throw new TimeUp();
        }
    }

    /** The table for a given depth (created the first time it is needed). */
    private Map<BeliefState, Double> cacheFor(int depth) {
        while (caches.size() <= depth) {
            caches.add(new HashMap<>());
        }
        return caches.get(depth);
    }

    private void clearCache() {
        for (Map<BeliefState, Double> table : caches) {
            table.clear();
        }
        cacheSize = 0;
    }


private Action chooseSilentMove(GameView view, Action attack, BeliefState opponentBeliefState) {
    BeliefState his = opponentBeliefState;
    if (his.getNbrOfStates() <= PREDICT_MAX_STATES) his = his.predict();
    double[][] danger = his.getIntactBoatProbabilities();

    double bestExposure = exposure(view.myBoard, danger) - MOVE_MARGIN;  // no move, with a margin
    Action bestAction = attack;                                          // attack alone = no move

    for (Action candidate : view.myBoard.getMoves(attack)) {
        if (!candidate.hasMove()) continue;
        double e = exposure(view.myBoard.afterMove(candidate), danger);
        if (e < bestExposure) {
            bestExposure = e;
            bestAction = candidate;
        }
    }
    return bestAction;
}

private double exposure(Board board, double[][] danger) {
    double sum = 0;
    for (int i = 0; i < board.boatCount(); i++) {
        Ship ship = board.boat(i);
        if (ship.isSunk()) continue;
        double weight = ship.isSonarBoat() ? W_SONAR_BOAT : 1.0;
        for (int j = 0; j < ship.length(); j++) {
            if (!ship.isDamaged(j)) sum += weight * danger[ship.cellRow(j)][ship.cellCol(j)];
        }
    }
    return sum;
}

}

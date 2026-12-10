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

// /**
//  *  (P)
//     *  (See the Notes.md file i left this here in case people do not see it)
//         Since our algo must be fast here are some constraints:

//             - No recursion / Bottom-up & iterative style only if possible.

//         For the algo, We have so many states that we must use a depth limit or/and even time 
//         limit since we need to be under 5s per move (both attack + defense).

//         We are limited to a AND-OR algorithm, Minimax from the course is a bad idea. 
//         unless we rework it, it does not take into account non-determinism.
//         We should use the probabilty to guide our state exploration. i would go towards ExpectiMax

//         We need to also need find some Evaluation function 

//         We can customily prune the tree as we need. ex: no sonar on the edges (makes no sense)

//         We can "cheat" by pre-calculating some information/ compressing it and putting 
//         inside the javafile. Pretty sure it is allowed. We just need to explain it on the oral defense.
//         ex: Best 2 initial moves both in defense and attack.

//         We can start easy then slowly add optimizations everywhere to minimize our time.

//         It is a bonus, but it will probably count for the marks so lets also code the bonus AI. 
//         probably MonteCarlo Search imo
//     (/P)
//  * 
//  */

// /**
//  * (P)
//  *      - Added some basic private information we will be using everywhere
//  *      - Also we have a HashMap that is our cache if we want to store info between turns
//  * (/P)
//  * AI
//  */

// /**
//  * YOUR AI. This is the only file you must complete. Your whole AI must be contained in this class: you may add
//  * fields, methods and nested classes to it, but no other class outside it. A new AI object is created for each
//  * game.
//  */
// public final class AI {

//     // Some basic info that will be static:
//     private static final int N = 7;
//     private static final int NUM_BOATS = 4;
//     private static final int[] BOAT_LENGTHS = {4, 3, 2, 2};
//     private static final int MAX_ACTIONS = 200;

//     //non static (diff everyturn or game):
//     private int turnCount = 0;
//     private int Sunk_Boats = 0;

//     //We can cache into a hash table values that we have alredy checked, to avoid repeated calculations
//     private final Map<BeliefState, Double> cache = new HashMap<>();

//     // helper class Node of the tree of belief states.
//     private class Node {
//         BeliefState state;
//         double value;
//     }

//     /** (P)
//      * We Need an evalutaion function we can use the following info: (maybe more)
//      * isWon()
//      * getScore() 
//      * getNbrOfSunkBoats()
//      * getNbrOfStates()
//      * isSonarAvailable()
//      * getPercept(i)
//      * getIntactBoatProbabilities()
//      * getBoatProbabilities()
//      * getSonarBoatProbabilities()
//      * isHit()
//      * 
//      * 
//      * In the end we can just create multiple AI classes with different evaluation functions then pitch them one agains the other
//      * then pick the best one.
//      */

//     /**
//      * Chooses where to place your boats at the beginning of a game (your fleet and your sonar boat).
//      * By default they are placed at random; you may change this.
//      * 
//      * Can be changed to pre-calculated/hardcoded solution later?
//      */
//     public Placement placeBoats(Config cfg, Random rnd) {
//         return Placement.random(cfg, rnd);
//     }

//     /**
//      * Chooses your next action: an optional silent move of one of your boats, and an attack (FIRE or SONAR).
//      *
//      * @param view                your grid (view.myBoard, to choose your silent move with getMoves) and the number
//      *                            of actions left before the limit (view.actionsLeft())
//      * @param beliefState         your belief state about the opponent's grid: all the states of his grid compatible
//      *                            with what you have observed so far
//      * @param opponentBeliefState the opponent's belief state about YOUR grid: what he may know about it
//      * @return the action to play: an attack (e.g. one of beliefState.getAttacks()), or one of the actions returned
//      *         by view.myBoard.getMoves(attack) to add a silent move
//      */
//     public Action findNextMove(GameView view, BeliefState beliefState, BeliefState opponentBeliefState) {
//         // TODO: replace this by your AND-OR search
//         return Action.fire(0, 0);
//     }
// }

/* (S) Still recursive (I think doing iterative won't really save us), but added pruning of highly unlikely states,
reduced branching factor for K_FIRE + K_sonar actions, added a very naive depth change (1 if state too big, DEPTH otherwise)

If you want to execute it, comment the class above, uncomment this one (cmd + / for both actions) and change the name  "AI_S" to just "AI",
I made extra precautions so that no one would confuse the classes accidentally
   (/S)
*/

public final class AI {

    /**
     * Number of our own attacks the search looks ahead. 1 = look only at the
     * immediate result of an attack.
     */
    private static final double PROB_CUTOFF = 0.03;
    private static final long TIME_LIMIT_MS = 3500;
    private static final int MAX_DEPTH = 10;

    private static final double W_P = 10.0; // weight of the points
    private static final double W_S = 5.0; // penalty while the enemy sonar is alive
    private static final double W_STATES = 1.0; // weight of the uncertainty

    private static final int BIG_STATE = 100000;
    private static final int K_FIRE = 5; // how many rocket squares we keep
    private static final int K_SONAR = 4; // how many sonar centres we keep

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

        return best != null ? best : Action.fire(0, 0); // that's a dumb way to deal with no best attack problem but
                                                        // it's okay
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

}

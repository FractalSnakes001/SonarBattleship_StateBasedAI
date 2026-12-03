/* (S) little debug class just to see what each important function returns, we don't need it,
it's just for easier understanding. It already has a main() inside just run the file. */

package battleship.players;

import battleship.belief.BeliefState;
import battleship.belief.Result;
import battleship.engine.Action;
import battleship.engine.Config;

public class Debug {
    public static void main(String[] args) {
        Config cfg = new Config();
        BeliefState b = BeliefState.initial(cfg);

        System.out.println("States at start: " + b.getNbrOfStates());
        System.out.println("Number of attacks: " + b.getAttacks().size());

        // --- Regular version: fire at D4 (row 3, col 3) ---
        Result r = b.extendsBeliefState(Action.fire(3, 3));
        System.out.println("\nREGULAR, fire D4: " + r.size() + " percepts");
        for (int i = 0; i < r.size(); i++) {
            System.out.println("  " + r.getPercept(i)
                + " | p=" + r.getProbability(i)
                + " | states=" + r.getNbrOfStates(i)
                + " | score=" + r.getScore(i) // scores are in Config. We get 1 point per each hit
                + " | belief state null? " + (r.getBeliefState(i) == null));
        }

        // --- Fast version: same attack ---
        Result f = b.extendsBeliefStateFast(Action.fire(3, 3));
        System.out.println("\nFAST, fire D4: " + f.size() + " percepts");
        for (int i = 0; i < f.size(); i++) {
            System.out.println("  " + f.getPercept(i)
                + " | p=" + f.getProbability(i)
                + " | states=" + f.getNbrOfStates(i)
                + " | belief state null? " + (f.getBeliefState(i) == null));
        }

        // --- Sonar: many more percepts ---
        Result s = b.extendsBeliefStateFast(Action.sonar(3, 3));
        System.out.println("\nFAST, sonar D4: " + s.size() + " percepts");
        for (int i = 0; i < Math.min(5, s.size()); i++) {
            System.out.println("  " + s.getPercept(i) + " | p=" + s.getProbability(i));
        }
    }
}

**Recherche (attaque)**

1. **Recherche AND-OR probabiliste, proche d'Expectimax.** Les nœuds OR (`orValue`, `searchRoot`) prennent le max sur les attaques. Les nœuds AND (`andValue`) font la somme des percepts pondérée par leur probabilité, ce qui gère le non-déterminisme.
2. **Approfondissement itératif.** La profondeur va de 1 à `MAX_DEPTH = 10`, et on garde le meilleur coup de la dernière profondeur terminée.
3. **Limite de temps.** Une deadline de 3,5 s est vérifiée par `checkTime()`, qui interrompt la recherche en lançant l'exception `TimeUp`. Si même la profondeur 1 n'est pas finie, on se rabat sur la roquette la plus probable.
4. **Profondeur adaptative.** Au-delà de 100 000 états (`BIG_STATE`), on ne cherche qu'à profondeur 1.
5. **Réduction du facteur de branchement.**
   - Roquettes : on garde les `K_FIRE = 5` cases avec la plus forte probabilité de toucher une partie de bateau intacte.
   - Sonars : on garde les `K_SONAR = 4` centres qui maximisent la somme de p(1−p) sur le carré 3×3, une mesure d'incertitude. Une case dont p vaut 0 ou 1 n'apporte rien à sonder.
6. **Élagage des percepts improbables.** Un percept de probabilité ≤ 0,03 (`PROB_CUTOFF`) est évalué directement au lieu d'être développé.
7. **Extension rapide au dernier niveau.** On utilise `extendsBeliefStateFast` quand `depth == 1`, au lieu de `extendsBeliefState`.
8. **Prise en compte des déplacements adverses.** On applique `predict()` sur chaque état de croyance enfant avant de continuer la recherche.
9. **Détection des états terminaux.** `isWon()` renvoie `WIN_VALUE = 1 000 000`.
10. **Suivi du bateau sonar ennemi.** Un booléen `sonarAlive` est propagé dans l'arbre. Il passe à faux quand on obtient le percept « SONAR BOAT SUNK », et on ne le vérifie que si un bateau a effectivement coulé.

**Évaluation**

11. **Fonction d'évaluation linéaire :** `10·score − 5·(sonar ennemi vivant) − 1·log(1 + nbÉtats)`. Elle combine les points, la menace du sonar et l'incertitude restante.

**Mémoïsation**

12. **Table de transposition (cache).**
    - Il y a une table par couple (profondeur, état du sonar), avec l'index `depth*2 + flag`.
    - Elle est conservée d'un tour à l'autre.
    - On n'y met que les petits états de croyance (≤ 20 000 états).
    - Elle est vidée entièrement au-delà de 200 000 entrées.
    - Des compteurs de hits et de misses servent au débogage.

**Défense**

13. **Placement dans les coins.** Les 4 coins sont mélangés au hasard, chaque bateau a une orientation aléatoire et le bateau sonar prend le coin restant. On vérifie le placement avec `check()`, et on revient au placement aléatoire s'il est invalide.
14. **Déplacement silencieux défensif.**
    - On construit une carte de danger à partir de l'état de croyance de l'adversaire, avec `predict()` s'il a ≤ 300 000 états.
    - On calcule l'« exposition » de notre flotte : la somme des dangers sur les cases non touchées, avec un poids de ×1,5 pour notre bateau sonar.
    - On ne bouge que si le gain dépasse une marge de 0,02 (`MOVE_MARGIN`).

**Robustesse**

15. **Garde-fous.** `topAttacks` ne renvoie jamais une liste vide, `Action.fire(0,0)` sert de secours si `best` est null, et il y a une solution de repli pour le placement.

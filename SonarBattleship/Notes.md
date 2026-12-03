Hello everyone, this file will to share ideas and to plan ahead. (ill copy this into the work java file in case people don't see the note file)

(P)
    Since our algo must be fast here are some constraints:

         - No recursion / Bottom-up & iterative style only if possible.

    For the algo, We have so many states that we must use a depth limit or/and even time 
    limit since we need to be under 5s per move (both attack + defense).

    We are limited to a AND-OR algorithm, Minimax from the course is a bad idea. 
    unless we rework it, it does not take into account non-determinism.
    We should use the probabilty to guide our state exploration. i would go towards ExpectiMax
    
    We need to also need find some Evaluation function 

    We can customily prune the tree as we need. ex: no sonar on the edges (makes no sense)

    We can "cheat" by pre-calculating some information/ compressing it and putting 
    inside the javafile. Pretty sure it is allowed. We just need to explain it on the oral defense.
    ex: Best 2 initial moves both in defense and attack.

    We can start easy then slowly add optimizations everywhere to minimize our time.

    It is a bonus, but it will probably count for the marks so lets also code the bonus AI. 
    probably MonteCarlo Search imo
(/P)

(S)

# Current Thoughts

## 1. Placement Strategy

Since there is no rule requiring a one-square distance between ships (the positions shown in the photo are valid), the main thing to consider is the sonar boat. If all boats are placed close together, a lucky opponent could use their sonar boat to reveal all ships in a single scan.

**Proposed solution:**

1. Place one ship randomly.
2. Reserve the 3x3 area around that ship.
3. Place the next ship randomly, avoiding previously reserved areas.
4. Repeat until all ships are placed.

The goal is to prevent the opponent's sonar from revealing multiple ships with a single scan.

<p align="center">
  <img src="image-1.png" width="300">
  <img src="image-2.png" width="300">
</p>

### Sonar boat protection

At the beginning, we always have the same initial probabilities.
I believe ship placement should be still random, however, we could at least protect our sonar boat by placing it in one of the four corners (chosen randomly), since it is arguably our most important ship.

## 2. Evaluation Functions

**The sonar boat is extremely valuable!**

Its main advantage is that it eliminates a large number of possible belief states. This is precisely what we want, so I feel like this should be rewarded very highly in our evaluation function.

My proposed formula is:

```text
Eval = X - W_states * log(N_states)
```
We can experiment with different values of `W_states` to find a good balance (same idea as regularisation in ML)

### 2.1. What about X?
The proposed variables to use were:    
    *isWon().    
    * getScore().            
    * getNbrOfSunkBoats().      
    * getNbrOfStates().       
    * isSonarAvailable() //**def no**.          
    * getPercept(i).        
    * getIntactBoatProbabilities().         
    * getBoatProbabilities().         
    * getSonarBoatProbabilities().      
    * isHit().          


**Comments:**

The number of points and the number of sunk ships overlap to some extent. We should either use one of them or introduce an intermediate variable.My idea would be to track: sunk ships and damaged (calculated based on the number of possible points remaining).But I still don't know how to calculate damaged ships properly, so let's leave that for now and simply use points.

### 2.2. IsSonarAvailable()

`IsSonarAvailable()` tells us whether MY sonar boat is available.

I don't think we can use this directly in the evaluation function. Because:
- Our search does not simulate the opponent's moves.
- Therefore, the availability of our own sonar boat will remain constant throughout the search.
- It doesn't tell us anything about the relative value of our possible actions.

But it would be useful to know whether the opponent still has their sonar boat.

In GameView we have view.opponentSonarAvailable -  a boolean indicating whether the opponent's sonar is currently available.

We could use it to create another variable that accounts for the threat posed by the opponent's sonar (because now it's just present so it would be constant in our eval)


## 3. Proposed Evaluation Function as for 03.12 14:00

My current proposition is:

```text
Eval = W_P * N_points
     - W_S * OpponentSonarAvailable
     - W_states * log(1 + N_states)
```

Where:

| Variable | Meaning |
|---|---|
| W_P | Weight assigned to points |
| N_points | Number of points earned |
| W_S | Weight assigned to the opponent's available sonar |
| OpponentSonarAvailable | 1 if available, 0 otherwise |
| W_states | Weight assigned to belief-state reduction |
| N_states | Number of possible configurations remaining |

The intuition:
- More points = better.
- Opponent still has sonar = potentially dangerous.
- Fewer possible belief states = better.


One problem with what I did here is: minimizing the number of belief states is not always equivalent to maximizing information gained so we should think about that...

(/S)
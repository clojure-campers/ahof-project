(ns brickbreaker.simulate
  (:require
    [brickbreaker.constants :as constants]
    [brickbreaker.game :as game]
    [brickbreaker.physics :as physics]))

(defn play-game
  "Returns the vector of states, from start state to game over (or max-ticks)."
  [{:keys [state decide max-ticks]}]
  (loop [states [state]]
    (let [current (peek states)]
      (if (or
            (game/game-over? current)
            (>= (:state/game-tick current) max-ticks))
        states
        (recur (conj states (game/step current (decide current))))))))

(defn paddle-x [state]
  (get-in state [:state/paddle-location :location/x]))

(defn paddle-hit?
  [prev current]
  (and (pos? (get-in prev [:state/ball-velocity :velocity/y]))
       (neg? (get-in current [:state/ball-velocity :velocity/y]))
       (== (get-in current [:state/ball-location :location/y])
           (- (physics/paddle-top current)
              (:constant/ball-radius constants/constants)))))

(defn max-velocity
  "This metric is for robustness. Calculates distance and time between paddle hits. Then returns the maximum velocity that was needed, normalized to the max possible speed (in current implemntation, this is a constant; ie. the speed of the paddle is always the same). A more robust bot would have a lower max velocity, in that it play to avoid forcing itself to move fast."
  [states]
  (let [paddle-speed (:constant/paddle-speed constants/constants)
        hit-states (keep (fn [[prev current]]
                           (when (paddle-hit? prev current)
                             current))
                         (partition 2 1 states))]
    (->> (cons (first states) hit-states)
         (partition 2 1)
         (map (fn [[a b]]
                (/ (abs (- (paddle-x b) (paddle-x a)))
                   (- (:state/game-tick b) (:state/game-tick a))
                   paddle-speed)))
         (reduce max 0)
         double)))

(defn score
  [states]
  (let [final-state (peek states)]
    {:percent-of-bricks-broken
     (/ (:state/bricks-broken final-state)
        (+ (count (:state/bricks-alive final-state))
           (:state/bricks-broken final-state)))
     :cleared (if (= :status/won
                     (:state/game-status final-state))
                1.0
                0.0)
     :max-velocity (max-velocity states)
     :bricks-per-tick
     (/ (:state/bricks-broken final-state)
        (:state/game-tick final-state))}))

#_(let [states (play-game {:state (game/new-game {:seed 42})
                           :decide brickbreaker.bots.simple/follow-ball
                           :max-ticks 100000})]
    (score states))

(defn play-many
  [{:keys [decide max-ticks game-count]}]
  (->> (range game-count)
       (#?(:clj pmap
                :cljs map)
        (fn [n]
          (play-game {:state (game/new-game {:seed n})
                      :decide decide
                      :max-ticks max-ticks})))
       (take game-count)
       (map (fn [states]
              (score states)))))

(defn mean
  [vals]
  (double (/ (apply + vals)
             (count vals))))

(defn average-score
  [scores]
  {:percent-of-bricks-broken
   (double (/ (apply + (map :percent-of-bricks-broken scores))
              (count scores)))
   :percent-of-games-cleared
   (double (/ (apply + (map :cleared scores))
              (count scores)))
   :max-max-velocity
   (apply max (map :max-velocity scores))
   :mean-max-velocity
   (mean (map :max-velocity scores))
   :bricks-per-tick
   (double (/ (apply + (map :bricks-per-tick scores))
              (count scores)))})

(defn failed-game-seeds
  [{:keys [decide max-ticks game-count]}]
  (->> (range game-count)
       (#?(:clj pmap
                :cljs map)
        (fn [n]
          {:seed n
           :states (play-game {:state (game/new-game {:seed n})
                               :decide decide
                               :max-ticks max-ticks})}))
       (take game-count)
       (remove (fn [{:keys [states]}]
                 (= :status/won
                    (:state/game-status (peek states)))))
       (map :seed)))


#_(average-score (play-many {:decide brickbreaker.bots.simple/follow-ball
                             :max-ticks 100000
                             :game-count 200}))
#_(average-score (play-many {:decide
                             brickbreaker.bots.simple/avoid-center
                             :max-ticks 100000
                             :game-count 500}))

#_(failed-game-seeds {:decide
                      brickbreaker.bots.simple/avoid-center
                      :max-ticks 100000
                      :game-count 5000})

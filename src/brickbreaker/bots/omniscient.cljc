(ns brickbreaker.bots.omniscient
  (:require
    [brickbreaker.constants :as constants]
    [brickbreaker.physics :as physics]))

(def search-depth 3)
(def later-break-discount 0.25)
(def win-value 1000)
(def cache-limit 100000)

(defonce cache (atom {}))

(defn ball-x [state]
  (get-in state [:state/ball-location :location/x]))

(defn paddle-crossing?
  "True when the next move-ball-y is the tick where the paddle can return the ball."
  [{:state/keys [ball-location ball-velocity] :as state}]
  (let [ball-radius (:constant/ball-radius constants/constants)
        top (physics/paddle-top state)
        y (:location/y ball-location)
        velocity-y (:velocity/y ball-velocity)]
    (and
      (pos? velocity-y)
      (<= (+ y ball-radius) top)
      (> (+ y velocity-y ball-radius) top))))

(defn next-crossing
  "Simulates the ball (paddle-independent) until it reaches paddle height.
   :moves is how many paddle moves happen before the paddle must be under the ball.
   :state is the state just before the move-ball-y of that tick."
  [state]
  (loop [current (assoc-in state [:state/paddle-location :location/x] -1e6)
         moves 1]
    (let [moved-x (physics/move-ball-x current)]
      (cond
        (empty? (:state/bricks-alive moved-x))
        {:won? true
         :moves moves
         :state moved-x}

        (paddle-crossing? moved-x)
        {:moves moves
         :state moved-x}

        :else
        (recur (-> moved-x
                   physics/move-ball-y
                   (update :state/game-tick inc))
               (inc moves))))))

(defn hit-positions
  "Paddle positions reachable within `moves` that are under the ball at `ball-x`."
  [{:keys [paddle-x moves ball-x]}]
  (let [{:constant/keys [paddle-speed paddle-width world-width]} constants/constants
        half-width (/ paddle-width 2)]
    (->> (range (- moves) (inc moves))
         (map (fn [step]
                (physics/clamp (+ paddle-x (* step paddle-speed))
                               half-width
                               (- world-width half-width))))
         distinct
         (filter (fn [x]
                   (<= (- x half-width) ball-x (+ x half-width)))))))

(defn bounce [crossing-state paddle-x]
  (-> crossing-state
      (assoc-in [:state/paddle-location :location/x] paddle-x)
      physics/move-ball-y
      (update :state/game-tick inc)))

(defn cache-key [crossing-state paddle-x depth]
  [(select-keys crossing-state [:state/ball-location
                                :state/ball-velocity
                                :state/bricks-alive])
   paddle-x
   depth])

(defn position-value
  "Value of returning the ball with the paddle at `paddle-x`.
   Bricks broken on the next pass; if none, a discounted look further ahead."
  [crossing-state paddle-x depth]
  (let [key (cache-key crossing-state paddle-x depth)]
    (if-let [cached (get @cache key)]
      cached
      (let [{:keys [won? moves state]} (next-crossing (bounce crossing-state paddle-x))
            bricks-broken (- (:state/bricks-broken state)
                             (:state/bricks-broken crossing-state))
            time-penalty (/ moves 1e6)
            value (cond
                    won?
                    (- win-value time-penalty)

                    (pos? bricks-broken)
                    (- bricks-broken time-penalty)

                    (pos? depth)
                    (->> (hit-positions {:paddle-x paddle-x
                                         :moves moves
                                         :ball-x (ball-x state)})
                         (map (fn [next-paddle-x]
                                (position-value state next-paddle-x (dec depth))))
                         (reduce max (- win-value))
                         (* later-break-discount))

                    :else
                    (- time-penalty))]
        (when (> (count @cache) cache-limit)
          (reset! cache {}))
        (swap! cache assoc key value)
        value))))

(defn bot [{:state/keys [paddle-location] :as state}]
  (let [{:keys [won? moves] crossing-state :state} (next-crossing state)
        paddle-x (:location/x paddle-location)
        ;; ties broken by x, so the target stays stable as the reachable set shrinks
        target (when-not won?
                 (->> (hit-positions {:paddle-x paddle-x
                                      :moves moves
                                      :ball-x (ball-x crossing-state)})
                      (sort-by (fn [x]
                                 [(position-value crossing-state x search-depth) x]))
                      last))
        target (or target (ball-x crossing-state))]
    (cond
      (< paddle-x target) :action/right
      (> paddle-x target) :action/left
      :else :action/none)))

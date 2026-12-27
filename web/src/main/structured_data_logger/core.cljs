(ns structured-data-logger.core
  (:require [clojure.string :as str]
            [tick.core :as t]
            [sci.core :as sci]))

(defn now-iso-str
  "Returns current ISO-8601 UTC timestamp string."
  []
  (str (t/instant)))

(defn- date->local-iso-str [d]
  (let [local-ms (- (.getTime d) (* (.getTimezoneOffset d) 60000))]
    (-> (js/Date. local-ms) (.toISOString) (.slice 0 19))))

(defn to-local-datetime-input
  "Converts an ISO timestamp to YYYY-MM-DDTHH:mm:ss for datetime-local input."
  [ts-str]
  (try
    (let [d (if (str/blank? ts-str) (js/Date.) (js/Date. ts-str))]
      (date->local-iso-str d))
    (catch :default _
      (date->local-iso-str (js/Date.)))))

(defn format-local-datetime
  "Formats an ISO-8601 UTC timestamp string into local YYYY-MM-DD HH:mm:ss
   for display."
  [ts-str]
  (if (str/blank? ts-str)
    ""
    (try
      (-> (js/Date. ts-str)
          date->local-iso-str
          (str/replace "T" " "))
      (catch :default _
        (str ts-str)))))

(defn from-local-datetime-input
  "Converts a datetime-local input value to an ISO-8601 UTC string."
  [local-dt-str]
  (try
    (if (str/blank? local-dt-str)
      (now-iso-str)
      (.toISOString (js/Date. local-dt-str)))
    (catch :default _
      (now-iso-str))))

(defn- generate-uuid []
  (str (random-uuid)))

(defn to-kebab-case
  "Converts input string into lower-kebab-case format."
  [s]
  (if (str/blank? s)
    ""
    (-> (str s)
        str/trim
        (str/replace #"([a-z0-9])([A-Z])" "$1-$2")
        (str/replace #"[_\s]+" "-")
        (str/replace #"-+" "-")
        (str/replace #"^-+|-+$" "")
        str/lower-case)))

(defn format-key-input
  "Normalizes key input as user types: lower-cases and turns spaces/underscores
   to hyphens while preserving typed hyphens, collapsing duplicate hyphens."
  [s]
  (if (str/blank? s)
    ""
    (-> (str s)
        (str/replace #"([a-z0-9])([A-Z])" "$1-$2")
        (str/replace #"[_\s]+" "-")
        (str/replace #"-+" "-")
        str/lower-case)))

(defn create-entry
  "Creates a structured entry map with id, timestamp, description, and data."
  [{:keys [id timestamp description data]}]
  {:id (or id (generate-uuid))
   :timestamp (or timestamp (now-iso-str))
   :description (or description "")
   :data (or data {})})

(defn recent-keys
  "Returns all keys used across entries, ordered by most recent use."
  [entries]
  (->> entries
       (sort-by :timestamp)
       reverse
       (mapcat (fn [e] (keys (:data e))))
       distinct
       vec))

(defn common-keys
  "Returns all keys used across entries, ordered by occurrence frequency."
  [entries]
  (let [freqs (frequencies (mapcat (comp keys :data) entries))]
    (->> freqs
         (sort-by (fn [[k cnt]] [(- cnt) (str k)]))
         (map first)
         vec)))

(defn blended-keys
  "Returns a blended list of recent and frequently used keys."
  [entries]
  (let [r (recent-keys entries)
        c (common-keys entries)
        n (min (count r) (count c))
        interleaved (interleave (take n r) (take n c))]
    (vec (distinct (concat interleaved r c)))))

(defn- non-blank-values [entries k]
  (->> entries
       (keep (fn [e] (get-in e [:data k])))
       (remove (fn [v] (or (nil? v) (str/blank? (str v)))))))

(defn recent-values
  "Returns non-blank values for key k ordered by most recent occurrence."
  [entries k]
  (-> (->> entries
           (sort-by :timestamp)
           reverse)
      (non-blank-values k)
      distinct
      vec))

(defn common-values
  "Returns non-blank values for key k ordered by frequency of occurrence."
  [entries k]
  (let [freqs (frequencies (non-blank-values entries k))]
    (->> freqs
         (sort-by (fn [[v cnt]] [(- cnt) (str v)]))
         (map first)
         vec)))

(defn all-known-keys
  "Returns all distinct string key names across entries, ordered by recency."
  [entries]
  (mapv name (recent-keys entries)))

(defn all-known-values
  "Returns all distinct string representations of non-blank values for a key."
  [entries k]
  (let [kw (if (keyword? k) k (keyword (str/trim (str k))))]
    (mapv str (recent-values entries kw))))

(defn filter-entries-by-keys
  "Filters entries to only those containing at least one of the selected keys.
  If selected-keys is empty, returns all entries unchanged."
  [entries selected-keys]
  (if (empty? selected-keys)
    (vec (or entries []))
    (let [key-set (set (map (fn [k]
                              (to-kebab-case
                               (if (keyword? k)
                                 (name k)
                                 (str/trim (str k)))))
                            selected-keys))]
      (filterv (fn [entry]
                 (let [entry-keys
                       (set (map (fn [k] (to-kebab-case (name k)))
                                 (keys (:data entry))))]
                   (some (fn [k] (contains? entry-keys k)) key-set)))
               (or entries [])))))

(defn filter-entries-by-query
  "Filters entries by case-insensitive substring match against description,
  timestamp, or any data key/value. Returns all entries when query is blank."
  [entries query]
  (if (str/blank? query)
    (vec (or entries []))
    (let [q (str/lower-case (str/trim query))
          matches-str? (fn [s]
                         (and (some? s)
                              (str/includes? (str/lower-case (str s)) q)))]
      (filterv
       (fn [entry]
         (or (matches-str? (:description entry))
             (matches-str? (:timestamp entry))
             (some (fn [[k v]]
                     (or (matches-str? (name k))
                         (matches-str? v)))
                   (:data entry))))
       (or entries [])))))

(defn average
  "Computes average of a collection of numbers."
  [coll]
  (when (seq coll)
    (double (/ (reduce + coll) (count coll)))))

(defn stddev
  "Computes population standard deviation of a collection of numbers."
  [coll]
  (when (seq coll)
    (let [n (count coll)
          mean (average coll)
          variance (/ (reduce + (map (fn [x] (Math/pow (- x mean) 2)) coll)) n)]
      (Math/sqrt variance))))

(defn intervals
  "Computes duration in seconds between consecutive timestamped entries."
  [entries]
  (let [sorted (sort-by :timestamp entries)]
    (->> (map vector sorted (rest sorted))
         (map (fn [[a b]]
                (try
                  (let [t1 (t/instant (:timestamp a))
                        t2 (t/instant (:timestamp b))]
                    (t/seconds (t/between t1 t2)))
                  (catch :default _ 0))))
         vec)))

(defn time-minus
  ([] (t/-))
  ([arg] (t/- arg))
  ([arg & args]
   (reduce (fn [acc d]
             (try
               (t/- acc d)
               (catch :default _
                 (t/<< acc d))))
           arg
           args)))

(defn time-plus
  ([] (t/+))
  ([arg] (t/+ arg))
  ([arg & args]
   (reduce (fn [acc d]
             (try
               (t/+ acc d)
               (catch :default _
                 (t/>> acc d))))
           arg
           args)))

(def tick-sci-ns
  {'instant t/instant
   'inst t/inst
   'now t/now
   'today t/today
   'epoch t/epoch
   'tomorrow t/tomorrow
   'yesterday t/yesterday
   'date t/date
   'time t/time
   'date-time t/date-time
   'year t/year
   'month t/month
   'day-of-month t/day-of-month
   'day-of-week t/day-of-week
   'hour t/hour
   'minute t/minute
   'second t/second
   'millisecond t/millisecond
   'duration t/duration
   'new-duration t/new-duration
   'new-period t/new-period
   'between t/between
   'nanos t/nanos
   'micros t/micros
   'millis t/millis
   'seconds t/seconds
   'minutes t/minutes
   'hours t/hours
   'days t/days
   'months t/months
   'years t/years
   'beginning t/beginning
   'end t/end
   'truncate t/truncate
   'ago t/ago
   'hence t/hence
   'int t/int
   '>> t/>>
   '<< t/<<
   '> t/>
   '< t/<
   '>= t/>=
   '<= t/<=
   '= t/=
   '- time-minus
   '+ time-plus})

(defn deg->rad
  "Converts degrees to radians."
  [deg]
  (* deg (/ (.-PI js/Math) 180)))

(defn haversine-distance
  "Calculates distance between two coordinate pairs in kilometers."
  [lat1 lon1 lat2 lon2]
  (let [r 6371.0
        dlat (deg->rad (- lat2 lat1))
        dlon (deg->rad (- lon2 lon1))
        lat1-rad (deg->rad lat1)
        lat2-rad (deg->rad lat2)
        sin-dlat-2 (js/Math.sin (/ dlat 2))
        sin-dlon-2 (js/Math.sin (/ dlon 2))
        a (+ (* sin-dlat-2 sin-dlat-2)
             (* (js/Math.cos lat1-rad)
                (js/Math.cos lat2-rad)
                sin-dlon-2
                sin-dlon-2))
        c (* 2 (js/Math.atan2 (js/Math.sqrt a) (js/Math.sqrt (- 1 a))))]
    (* r c)))

(defn format-coordinates
  "Formats latitude and longitude to fixed 6 decimal places
   (e.g. '37.774900, -122.419400')."
  [lat lon]
  (try
    (let [n-lat (if (number? lat) lat (js/parseFloat (str/trim (str lat))))
          n-lon (if (number? lon) lon (js/parseFloat (str/trim (str lon))))]
      (when (and (number? n-lat) (not (js/isNaN n-lat))
                 (number? n-lon) (not (js/isNaN n-lon)))
        (str (.toFixed n-lat 6) ", " (.toFixed n-lon 6))))
    (catch :default _ nil)))

(defn parse-coordinates
  "Parses a coordinate string 'lat, lon' or vector [lat lon] into [lat lon]."
  [v]
  (try
    (cond
      (and (vector? v) (= 2 (count v)))
      (let [[lat lon] v
            n-lat (if (number? lat) lat (js/parseFloat (str/trim (str lat))))
            n-lon (if (number? lon) lon (js/parseFloat (str/trim (str lon))))]
        (when (and (number? n-lat) (not (js/isNaN n-lat))
                   (number? n-lon) (not (js/isNaN n-lon)))
          [n-lat n-lon]))

      (string? v)
      (let [parts (str/split (str/trim v) #",\s*")]
        (when (= 2 (count parts))
          (let [n-lat (js/parseFloat (first parts))
                n-lon (js/parseFloat (second parts))]
            (when (and (not (js/isNaN n-lat)) (not (js/isNaN n-lon)))
              [n-lat n-lon]))))

      :else nil)
    (catch :default _ nil)))

(defn is-location-key?
  "Checks if a key (keyword or string) represents a geographic location."
  [k]
  (when k
    (let [k-str (to-kebab-case (name k))]
      (contains? #{"location" "gps" "coordinates" "coordinate"
                   "geo" "lat-lon" "lat-long"}
                 k-str))))

(defn make-map-link
  "Returns a map search URL for the given latitude and longitude."
  [lat lon]
  (when-let [coords (format-coordinates lat lon)]
    (let [[formatted-lat formatted-lon] (str/split coords #",\s*")]
      (str "https://www.google.com/maps/search/?api=1&query="
           formatted-lat "," formatted-lon))))

(defn make-sci-ctx
  "Builds a SCI context populated with data analysis helper functions."
  [context-map]
  (let [sym-bindings (into {}
                           (map (fn [[k v]] [(symbol (name k)) v]))
                           context-map)]
    (sci/init
     {:namespaces {'tick.core tick-sci-ns
                   't tick-sci-ns}
      :aliases {'t 'tick.core}
      :bindings (merge {'average average
                        'stddev stddev
                        'intervals intervals
                        'recent-keys recent-keys
                        'common-keys common-keys
                        'blended-keys blended-keys
                        'recent-values recent-values
                        'common-values common-values
                        'all-known-keys all-known-keys
                        'all-known-values all-known-values
                        'filter-entries-by-keys filter-entries-by-keys
                        'to-kebab-case to-kebab-case
                        'parse-coordinates parse-coordinates
                        'format-coordinates format-coordinates
                        'haversine-distance haversine-distance}
                       sym-bindings)})))

(defn eval-sci
  "Evaluates Clojure code in SCI within the given context bindings."
  [code-str context-map]
  (try
    (let [ctx (make-sci-ctx context-map)
          res (sci/eval-string* ctx code-str)]
      {:result res
       :error nil})
    (catch :default e
      {:result nil
       :error (.-message e)})))

(defn create-put-op
  "Creates a client put operation for an entry."
  [entry]
  {:client-tx-id (generate-uuid)
   :op "put"
   :entry (assoc entry :updated-at (or (:updated-at entry) (now-iso-str)))})

(defn create-delete-op
  "Creates a client delete operation for an entry id."
  [id]
  {:client-tx-id (generate-uuid)
   :op "delete"
   :id id
   :deleted-at (now-iso-str)})

(defn valid-entry?
  "Returns true if e is a valid entry map with non-blank id and timestamp."
  [e]
  (boolean
   (and (map? e)
        (string? (:id e))
        (not (str/blank? (:id e)))
        (string? (:timestamp e))
        (not (str/blank? (:timestamp e))))))

(defn apply-transaction
  "Applies a single transaction or operation to an entries vector."
  [entries tx]
  (let [clean-entries (filterv valid-entry? (or entries []))
        op-name (name (or (:op tx) "put"))]
    (case op-name
      "delete"
      (let [target-id (or (:id tx) (get-in tx [:entry :id]))]
        (if (and (string? target-id) (not (str/blank? target-id)))
          (vec (remove (fn [e] (= (:id e) target-id)) clean-entries))
          clean-entries))

      "put"
      (let [entry (:entry tx)]
        (if (valid-entry? entry)
          (let [eid (:id entry)
                existing-idx (first (keep-indexed
                                     (fn [idx item]
                                       (when (= (:id item) eid) idx))
                                     clean-entries))]
            (if existing-idx
              (assoc clean-entries existing-idx entry)
              (conj clean-entries entry)))
          clean-entries))

      clean-entries)))

(defn sort-entries-descending
  "Filters valid entries and sorts them in reverse chronological order."
  [entries]
  (->> (or entries [])
       (filterv valid-entry?)
       (sort-by :timestamp)
       reverse
       vec))

(defn group-entries-by-key
  "Groups valid entries by normalized key name, ordered using blended-keys
   (matching suggested keys), with each group's entries ordered by timestamp
   descending."
  [entries]
  (let [sorted (sort-entries-descending entries)
        grouped (reduce
                 (fn [acc entry]
                   (let [ks (->> (keys (:data entry))
                                 (map (fn [k] (to-kebab-case (name k))))
                                 (remove str/blank?)
                                 distinct)]
                     (reduce (fn [m k-str]
                               (update m k-str (fnil conj []) entry))
                             acc
                             ks)))
                 {}
                 sorted)
        key-order (->> (blended-keys sorted)
                       (map (fn [k] (to-kebab-case (name k))))
                       (remove str/blank?)
                       distinct
                       (filter (fn [k-str] (contains? grouped k-str))))]
    (mapv (fn [k-str]
            {:key k-str :entries (get grouped k-str)})
          key-order)))

(defn apply-transactions
  "Applies an ordered collection of transactions to an entries vector,
   and ensures the result is sorted chronologically by timestamp."
  [entries txs]
  (let [clean (filterv valid-entry? (or entries []))
        updated (reduce apply-transaction clean (or txs []))]
    (vec (sort-by :timestamp updated))))

(defn reconcile-client-state
  "Reconciles client state after receiving transactions from the server.
   Preserves pending operations added concurrently during sync."
  [{:keys [entries pending-ops in-flight-ops received-txs]}]
  (let [acked-ids (into #{} (keep :client-tx-id in-flight-ops))
        remaining-pending (vec (remove (fn [op]
                                         (and (:client-tx-id op)
                                              (acked-ids (:client-tx-id op))))
                                       (or pending-ops [])))
        with-remote (apply-transactions (filterv valid-entry? (or entries []))
                                        received-txs)
        final-entries (apply-transactions with-remote remaining-pending)]
    {:entries (filterv valid-entry? final-entries)
     :pending-ops remaining-pending}))

(defn prepare-sync-payload
  "Constructs sync request payload. If force-since-tx-id is provided,
   it overrides last-tx-id (useful for resetting to 0 on settings change)."
  [{:keys [last-tx-id pending-ops force-since-tx-id]}]
  {:since-tx-id (if (some? force-since-tx-id)
                  force-since-tx-id
                  (or last-tx-id 0))
   :operations (or pending-ops [])})

(defn queue-entries-for-sync
  "Appends put operations for all valid entries not already queued in
   pending-ops, preserving any existing pending operations."
  [entries pending-ops]
  (let [existing-ops (vec (or pending-ops []))
        queued-ids (into #{}
                         (keep (fn [op]
                                 (when (= "put"
                                          (name (or (:op op) "put")))
                                   (get-in op [:entry :id]))))
                         existing-ops)
        new-ops (->> (or entries [])
                     (filter valid-entry?)
                     (remove (fn [e] (contains? queued-ids (:id e))))
                     (mapv create-put-op))]
    (into existing-ops new-ops)))

(def email-regex #"^[^\s@]+@[^\s@]+\.[^\s@]+$")

(defn valid-email?
  "Checks whether string s is a valid email address."
  [s]
  (boolean (and (string? s) (re-matches email-regex (str/trim s)))))

(defn sync-settings-dirty?
  "Checks whether candidate sync settings differ from saved settings."
  [saved current]
  (let [normalize (fn [m]
                    {:user-id (or (:user-id m) "")
                     :username (or (:username m) "")
                     :password (or (:password m) "")})]
    (not= (normalize saved) (normalize current))))

(defn resolve-base-path
  "Resolves the application context base path from a URL pathname.
   Returns '/journal/' if the pathname starts with '/journal', otherwise '/'."
  [pathname]
  (let [p (str pathname)]
    (if (or (= p "/journal")
            (str/starts-with? p "/journal/"))
      "/journal/"
      "/")))

(defn tab->hash
  "Converts a tab keyword to a URL hash string."
  [tab]
  (case tab
    :keys "#keys"
    :new "#new"
    :dashboard "#dashboard"
    :settings "#settings"
    "#entries"))

(defn normalize-default-tab
  "Normalizes a default tab value to a valid tab keyword, defaulting to
   :entries."
  [tab]
  (let [k (if (keyword? tab)
            tab
            (some-> tab str str/trim str/lower-case keyword))]
    (if (contains? #{:entries :keys :new :dashboard :settings} k)
      k
      :entries)))

(defn hash->tab
  "Converts a URL hash string (with or without '#') into a tab keyword."
  ([h] (hash->tab h :entries))
  ([h default-tab]
   (let [clean (some-> h str (str/replace #"^#" "") str/trim str/lower-case)]
     (case clean
       "entries" :entries
       "keys" :keys
       "new" :new
       "dashboard" :dashboard
       "settings" :settings
       (normalize-default-tab default-tab)))))

(defn normalize-theme
  "Normalizes a theme value to :dark, :light, or :auto (defaulting to :auto)."
  [t]
  (cond
    (or (= t :dark) (= t "dark")) :dark
    (or (= t :light) (= t "light")) :light
    :else :auto))

(defn next-theme
  "Cycles theme keyword: :auto -> :light -> :dark -> :auto."
  [t]
  (case (normalize-theme t)
    :auto :light
    :light :dark
    :dark :auto))

(defn resolve-theme
  "Resolves :auto theme using prefers-dark?, returning :dark or :light."
  [theme prefers-dark?]
  (let [t (normalize-theme theme)]
    (if (= t :auto)
      (if prefers-dark? :dark :light)
      t)))

(defn elapsed-seconds-between
  "Returns non-negative seconds between older-ts and newer-ts, or nil."
  [older-ts newer-ts]
  (try
    (when (and (string? older-ts) (not (str/blank? older-ts))
               (string? newer-ts) (not (str/blank? newer-ts)))
      (let [t1 (t/instant older-ts)
            t2 (t/instant newer-ts)
            secs (t/seconds (t/between t1 t2))]
        (when (and (number? secs) (not (neg? secs)))
          secs)))
    (catch :default _ nil)))

(defn format-elapsed-duration
  "Formats a non-negative duration in seconds into 1-2 compact units."
  [total-seconds]
  (let [s (max 0 (int total-seconds))
        days (quot s 86400)
        rem-d (rem s 86400)
        hours (quot rem-d 3600)
        rem-h (rem rem-d 3600)
        mins (quot rem-h 60)
        secs (rem rem-h 60)]
    (cond
      (pos? days) (if (pos? hours)
                    (str days "d " hours "h")
                    (str days "d"))
      (pos? hours) (if (pos? mins)
                     (str hours "h " mins "m")
                     (str hours "h"))
      (pos? mins) (if (pos? secs)
                    (str mins "m " secs "s")
                    (str mins "m"))
      :else (str secs "s"))))

(defn average-interval-seconds
  "Returns the mean interval in seconds between consecutive entries, or nil
   if fewer than two valid timestamped entries exist."
  [entries]
  (let [sorted (->> (or entries [])
                    (filter valid-entry?)
                    (sort-by :timestamp))
        diffs (keep (fn [[a b]]
                      (elapsed-seconds-between (:timestamp a)
                                               (:timestamp b)))
                    (map vector sorted (rest sorted)))]
    (average diffs)))

(defn interval-stats
  "Returns {:median :min :max :count} of consecutive intervals in seconds,
   or nil if fewer than two valid timestamped entries exist."
  [entries]
  (let [sorted (->> (or entries [])
                    (filter valid-entry?)
                    (sort-by :timestamp))
        diffs (keep (fn [[a b]]
                      (elapsed-seconds-between (:timestamp a)
                                               (:timestamp b)))
                    (map vector sorted (rest sorted)))]
    (when (seq diffs)
      (let [sorted-diffs (vec (sort diffs))
            n (count sorted-diffs)
            mid (quot n 2)
            median (if (odd? n)
                     (nth sorted-diffs mid)
                     (/ (+ (nth sorted-diffs (dec mid))
                           (nth sorted-diffs mid))
                        2.0))]
        {:median median
         :min (first sorted-diffs)
         :max (last sorted-diffs)
         :count n}))))

(def ^:private month-short-names
  ["Jan" "Feb" "Mar" "Apr" "May" "Jun"
   "Jul" "Aug" "Sep" "Oct" "Nov" "Dec"])

(defn monthly-activity-buckets
  "Returns a chronological vector of monthly entry counts ending at now-iso."
  ([entries now-iso]
   (monthly-activity-buckets entries now-iso 12))
  ([entries now-iso months]
   (let [d (js/Date. (str now-iso))
         t (.getTime d)]
     (if (or (js/Number.isNaN t) (not (pos? months)))
       []
       (let [end-year (.getUTCFullYear d)
             end-month (.getUTCMonth d)
             counts (frequencies
                     (keep (fn [e]
                             (when (valid-entry? e)
                               (let [ts (:timestamp e)]
                                 (when (and (string? ts) (>= (count ts) 7))
                                   (subs ts 0 7)))))
                           (or entries [])))
             total-end (+ (* end-year 12) end-month)
             start-idx (- total-end (dec months))]
         (mapv (fn [idx]
                 (let [y (Math/floor (/ idx 12))
                       m (mod idx 12)
                       m-str (if (< m 9) (str "0" (inc m)) (str (inc m)))
                       ym (str y "-" m-str)]
                   {:month ym
                    :short-label (nth month-short-names m)
                    :count (get counts ym 0)}))
               (range start-idx (inc total-end))))))))

(defn parse-numeric-value
  "Parses a finite number from a number or numeric string, or returns nil."
  [v]
  (cond
    (number? v)
    (when (js/Number.isFinite v) (double v))

    (string? v)
    (let [s (str/trim v)]
      (when (and (not (str/blank? s))
                 (re-matches #"^[+-]?(?:\d+\.?\d*|\.\d+)$" s))
        (let [n (js/Number s)]
          (when (js/Number.isFinite n) n))))

    :else nil))

(defn entry-numeric-value
  "Returns the parsed numeric value for normalized key k in entry, or nil."
  [entry k]
  (let [target (to-kebab-case (if (keyword? k) (name k) (str k)))]
    (some (fn [[ek ev]]
            (when (= (to-kebab-case (name ek)) target)
              (parse-numeric-value ev)))
          (:data entry))))

(defn numeric-series
  "Returns valid entries with numeric values for k, sorted ascending."
  [entries k]
  (->> (or entries [])
       (filter valid-entry?)
       (sort-by :timestamp)
       (keep (fn [e]
               (when-let [v (entry-numeric-value e k)]
                 {:timestamp (:timestamp e) :value v})))
       vec))

(defn time-weighted-average
  "Computes trapezoidal time-weighted average for numeric values of k,
   or directly from a precomputed numeric-series."
  ([pts]
   (when (>= (count pts) 2)
     (let [{:keys [area total-dt]}
           (reduce (fn [{:keys [area total-dt]} [a b]]
                     (if-let [dt (elapsed-seconds-between
                                  (:timestamp a)
                                  (:timestamp b))]
                       (if (pos? dt)
                         {:area (+ area (* 0.5 (+ (:value a) (:value b)) dt))
                          :total-dt (+ total-dt dt)}
                         {:area area :total-dt total-dt})
                       {:area area :total-dt total-dt}))
                   {:area 0.0 :total-dt 0.0}
                   (map vector pts (rest pts)))]
       (when (pos? total-dt)
         (/ area total-dt)))))
  ([entries k]
   (time-weighted-average (numeric-series entries k))))

(defn rate-of-change-per-second
  "Computes overall rate of change per second from first to last numeric entry,
   or directly from a precomputed numeric-series."
  ([pts]
   (when (>= (count pts) 2)
     (let [first-pt (first pts)
           last-pt (last pts)
           dt (elapsed-seconds-between (:timestamp first-pt)
                                       (:timestamp last-pt))]
       (when (and dt (pos? dt))
         (/ (- (:value last-pt) (:value first-pt)) dt)))))
  ([entries k]
   (rate-of-change-per-second (numeric-series entries k))))

(defn numeric-deltas
  "Returns a vector of {:timestamp :value} consecutive deltas from pts."
  [pts]
  (if (< (count pts) 2)
    []
    (mapv (fn [[a b]]
            {:timestamp (:timestamp b)
             :value (- (:value b) (:value a))})
          (map vector pts (rest pts)))))

(defn monotonic-counter?
  "Returns true when pts has 3+ entries, all deltas >= 0, and at least one > 0."
  [pts]
  (let [deltas (map :value (numeric-deltas pts))]
    (boolean
     (and (>= (count pts) 3)
          (every? (fn [d] (>= d 0)) deltas)
          (some pos? deltas)))))

(defn sparkline-points
  "Maps a numeric-series to {:points [{:x :y :timestamp :value}] :min :max
   :latest} within width x height with padding, or nil if < 2 valid points."
  [pts width height pad]
  (let [valid (keep (fn [pt]
                      (let [t (.getTime (js/Date. (str (:timestamp pt))))
                            v (:value pt)]
                        (when (and (not (js/Number.isNaN t))
                                   (number? v))
                          (assoc pt :t t))))
                    (or pts []))]
    (when (>= (count valid) 2)
      (let [ts (map :t valid)
            vs (map :value valid)
            min-t (apply min ts)
            max-t (apply max ts)
            min-v (apply min vs)
            max-v (apply max vs)
            dt (- max-t min-t)
            dv (- max-v min-v)
            inner-w (- width (* 2 pad))
            inner-h (- height (* 2 pad))
            n (count valid)
            mapped (map-indexed
                    (fn [idx pt]
                      (let [x (if (pos? dt)
                                (+ pad (* inner-w (/ (- (:t pt) min-t) dt)))
                                (+ pad (* inner-w (/ idx (dec n)))))
                            y (if (pos? dv)
                                (- (- height pad)
                                   (* inner-h (/ (- (:value pt) min-v) dv)))
                                (/ height 2.0))]
                        {:x x
                         :y y
                         :timestamp (:timestamp pt)
                         :value (:value pt)}))
                    valid)]
        {:points (vec mapped)
         :min min-v
         :max max-v
         :latest (:value (last valid))
         :zero-y (when (and (<= min-v 0) (>= max-v 0))
                   (if (pos? dv)
                     (- (- height pad) (* inner-h (/ (- 0 min-v) dv)))
                     (/ height 2.0)))}))))

(defn format-number
  "Formats a number with up to 2 decimal places, stripping trailing zeros."
  [n]
  (let [rounded (/ (js/Math.round (* n 100)) 100)
        clean (if (zero? rounded) 0 rounded)]
    (-> (.toFixed clean 2)
        (str/replace #"(\.\d*?[1-9])0+$" "$1")
        (str/replace #"\.0+$" ""))))

(defn format-signed-delta
  "Formats a numeric difference with an explicit + or - sign (0 has no sign)."
  [n]
  (let [s (format-number n)]
    (cond
      (= s "0") "0"
      (str/starts-with? s "-") s
      :else (str "+" s))))

(defn format-rate-of-change
  "Formats rate-per-sec scaled to /d, /h, /m, or /s based on span-seconds."
  [rate-per-sec span-seconds]
  (let [[unit mult] (cond
                      (>= span-seconds 86400) ["/d" 86400]
                      (>= span-seconds 3600) ["/h" 3600]
                      (>= span-seconds 60) ["/m" 60]
                      :else ["/s" 1])]
    (str (format-signed-delta (* rate-per-sec mult)) unit)))

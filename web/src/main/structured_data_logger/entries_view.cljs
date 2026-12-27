(ns structured-data-logger.entries-view
  (:require [helix.core :refer [defnc $]]
            [helix.hooks :as hooks]
            [helix.dom :as d]
            [clojure.string :as str]
            [structured-data-logger.core :as core]
            [structured-data-logger.geolocation :as geo]))

(def default-page-size 50)

(def chevron-right-symbol "\u25B8")
(def chevron-down-symbol "\u25BE")

(defnc load-more-controls
  [{:keys [remaining on-show-more on-show-all]}]
  (when (pos? remaining)
    (d/div
     {:class "load-more-container"}
     (d/button
      {:type "button"
       :class "btn btn-secondary load-more-btn"
       :on-click on-show-more}
      (str "More (" remaining ")"))
     (d/button
      {:type "button"
       :class "btn btn-secondary load-more-all-btn"
       :on-click on-show-all}
      "All"))))

(defn format-kv
  "Formats a key and value for display. When a key doesn't have a value,
   does not show the ':'."
  [k v]
  (let [k-str (name k)
        v-str (when (some? v) (str v))]
    (if (or (nil? v-str) (str/blank? v-str))
      k-str
      (str k-str ": " v-str))))

(defnc format-kv-component [{:keys [k v]}]
  (let [coords (when (core/is-location-key? k)
                 (core/parse-coordinates v))]
    (if coords
      (let [[lat lon] coords
            map-url (core/make-map-link lat lon)
            display-text (format-kv k (core/format-coordinates lat lon))]
        (d/a {:href map-url
              :target "_blank"
              :rel "noopener noreferrer"
              :class "location-link"
              :title "Open location in Maps"}
             (d/span {:class "location-icon"} geo/gps-symbol)
             " "
             display-text))
      (d/span (format-kv k v)))))

(defnc entry-gap-divider
  [{:keys [elapsed-label value-delta-label]}]
  (d/div
   {:class "entry-gap-divider"}
   (d/div
    {:class "entry-gap-pill"}
    (when elapsed-label
      (d/span {:class "entry-gap-elapsed"} elapsed-label))
    (when (and elapsed-label value-delta-label)
      (d/span {:class "entry-gap-sep"} "\u00B7"))
    (when value-delta-label
      (d/span {:class "entry-gap-delta"} value-delta-label)))))

(defnc since-latest-divider
  [{:keys [latest-timestamp now-fn tick-ms]}]
  (let [get-now (or now-fn core/now-iso-str)
        [now-ts set-now-ts] (hooks/use-state (fn [] (get-now)))]
    (hooks/use-effect
     [latest-timestamp now-fn tick-ms]
     (set-now-ts (get-now))
     (let [interval-ms (or tick-ms 1000)
           id (js/setInterval (fn [] (set-now-ts (get-now))) interval-ms)]
       (fn [] (js/clearInterval id))))
    (when-let [since-secs (when latest-timestamp
                            (core/elapsed-seconds-between
                             latest-timestamp
                             now-ts))]
      ($ entry-gap-divider
         {:elapsed-label (str (core/format-elapsed-duration since-secs)
                              " ago")}))))

(defnc entry-list-item
  [{:keys [entry on-edit on-delete actions-visible? on-toggle-actions]}]
  (let [controlled? (some? on-toggle-actions)
        [local-visible? set-local-visible!] (hooks/use-state false)
        visible? (if controlled? (boolean actions-visible?) local-visible?)
        [confirming-delete? set-confirming-delete!] (hooks/use-state false)
        delete-btn-ref (hooks/use-ref nil)]
    (hooks/use-effect
     [visible?]
     (when-not visible?
       (set-confirming-delete! false))
     nil)
    (hooks/use-effect
     [confirming-delete?]
     (when (and confirming-delete? (exists? js/document))
       (let [on-doc-click
             (fn [e]
               (let [btn (.-current delete-btn-ref)]
                 (when-not (and btn (.contains btn (.-target e)))
                   (set-confirming-delete! false))))]
         (.addEventListener js/document "click" on-doc-click)
         #(.removeEventListener js/document "click" on-doc-click))))
    (d/div
     {:class "entry-list-item"
      :on-click (fn [e]
                  (let [target (.-target e)]
                    (when-not (and target
                                   (fn? (.-closest target))
                                   (.closest target "a,button"))
                      (if controlled?
                        (on-toggle-actions entry)
                        (set-local-visible! (not local-visible?))))))}
     (d/div
      {:class "entry-content"}
      (d/div
       {:class "entry-header"}
       (d/span (core/format-local-datetime (:timestamp entry))))
      (d/div {:class "entry-desc"} (:description entry))
      (when (seq (:data entry))
        (d/div
         {:class "entry-kv-list"}
         (for [[k v] (:data entry)]
           (d/span {:key (str k) :class "badge"}
                   ($ format-kv-component {:k k :v v}))))))
     (when visible?
       (d/div
        {:class "entry-actions"}
        (d/a
         {:class "btn btn-secondary btn-small"
          :href "#new"
          :on-click #(when on-edit (on-edit entry))}
         "Edit")
        (d/button
         {:ref delete-btn-ref
          :class "btn btn-danger btn-small"
          :on-click (fn []
                      (if confirming-delete?
                        (do
                          (set-confirming-delete! false)
                          (when on-delete (on-delete entry)))
                        (set-confirming-delete! true)))}
         (if confirming-delete? "Really?" "Delete")))))))

(defnc entries-list-view
  [{:keys [entries on-edit on-delete page-size]}]
  (let [eff-page-size (or page-size default-page-size)
        [selected-keys set-selected-keys] (hooks/use-state #{})
        [search-query set-search-query] (hooks/use-state "")
        [visible-count set-visible-count] (hooks/use-state eff-page-size)
        [active-entry-id set-active-entry-id] (hooks/use-state nil)
        [filters-expanded? set-filters-expanded!] (hooks/use-state false)
        clean-entries (hooks/use-memo
                       [entries]
                       (core/sort-entries-descending entries))
        all-k (hooks/use-memo
               [clean-entries]
               (mapv name (core/blended-keys clean-entries)))
        filtered-entries (-> clean-entries
                             (core/filter-entries-by-keys selected-keys)
                             (core/filter-entries-by-query search-query))
        visible-entries (take visible-count filtered-entries)
        remaining (- (count filtered-entries) (count visible-entries))]
    (hooks/use-effect
     [selected-keys search-query eff-page-size]
     (set-visible-count eff-page-size)
     nil)
    (d/div
     {:class "card"}
     (when (seq clean-entries)
       (d/div
        {:class "entry-toolbar"}
        (d/input
         {:type "search"
          :class "entry-search-input"
          :placeholder "Search entries..."
          :aria-label "Search entries"
          :value search-query
          :on-change (fn [e] (set-search-query (.. e -target -value)))})
        (when (seq all-k)
          (d/button
           {:type "button"
            :class "entry-filter-toggle"
            :aria-expanded (boolean filters-expanded?)
            :on-click (fn [] (set-filters-expanded! (not filters-expanded?)))}
           (d/span
            {:class "entry-filter-title"}
            (d/span {:class "entry-filter-chevron"}
                    (if filters-expanded?
                      chevron-down-symbol
                      chevron-right-symbol))
            (d/span {:class "entry-filter-label"} "Filter by key"))
           (when (seq selected-keys)
             (d/span {:class "badge"} (str (count selected-keys))))))))
     (when (and (seq all-k) filters-expanded?)
       (d/div
        {:class "entry-filter-bar"}
        (d/div
         {:class "chip-row"}
         (d/span
          {:class (str "chip" (when (empty? selected-keys) " active"))
           :on-click (fn [] (set-selected-keys #{}))}
          "All")
         (for [k all-k]
           (let [k-str (core/to-kebab-case k)
                 active? (contains? selected-keys k-str)]
             (d/span
              {:key (str "filter-key-" k)
               :class (str "chip" (when active? " active"))
               :on-click (fn []
                           (set-selected-keys
                            (if active?
                              (disj selected-keys k-str)
                              (conj selected-keys k-str))))}
              k-str))))))
     (if (empty? clean-entries)
       (d/p {:class "entries-empty-notice"}
            (str "No journal entries recorded yet. "
                 "Click '+ New' to create one."))
       (if (empty? filtered-entries)
         (d/p {:class "entries-empty-notice"}
              "No entries match the selected filters.")
         (d/div
          (for [entry visible-entries]
            ($ entry-list-item
               {:key (:id entry)
                :entry entry
                :actions-visible? (= active-entry-id (:id entry))
                :on-toggle-actions
                (fn [e]
                  (set-active-entry-id
                   (if (= active-entry-id (:id e)) nil (:id e))))
                :on-edit on-edit
                :on-delete on-delete}))
          ($ load-more-controls
             {:remaining remaining
              :on-show-more (fn []
                              (set-visible-count
                               (+ visible-count eff-page-size)))
              :on-show-all (fn []
                             (set-visible-count (count filtered-entries)))})))))))

(defnc activity-strip [{:keys [entries now-fn]}]
  (let [now-iso (if now-fn (now-fn) (.toISOString (js/Date.)))
        buckets (core/monthly-activity-buckets entries now-iso 12)
        max-count (reduce max 0 (map :count buckets))
        total (reduce + 0 (map :count buckets))]
    (when (seq buckets)
      (d/div
       {:class "activity-strip"
        :role "img"
        :aria-label (str "12-month activity: " total " entries")}
       (d/div
        {:class "activity-strip-cells"}
        (for [b buckets]
          (let [cnt (:count b)
                lvl (if (zero? cnt)
                      0
                      (+ 1 (min 3 (int (* 3 (/ cnt max-count))))))]
            (d/div
             {:key (:month b)
              :class (str "activity-cell activity-cell-" lvl)
              :title (str (:month b) ": " cnt " "
                          (if (= 1 cnt) "entry" "entries"))}))))
       (d/div
        {:class "activity-strip-labels"}
        (d/span (:month (first buckets)))
        (d/span (:month (last buckets))))))))

(defnc numeric-sparkline [{:keys [points]}]
  (let [deltas (core/numeric-deltas points)
        can-delta? (>= (count deltas) 2)
        default-mode (if (and can-delta? (core/monotonic-counter? points))
                       :delta
                       :values)
        [mode set-mode] (hooks/use-state default-mode)
        eff-mode (if (and (= mode :delta) can-delta?) :delta :values)
        active-pts (if (= eff-mode :delta) deltas points)]
    (when-let [data (core/sparkline-points active-pts 240 44 4)]
      (let [pts (:points data)
            points-str (str/join
                        " "
                        (map (fn [p]
                               (str (core/format-number (:x p))
                                    ","
                                    (core/format-number (:y p))))
                             pts))
            last-pt (last pts)
            fmt (if (= eff-mode :delta)
                  core/format-signed-delta
                  core/format-number)
            min-s (fmt (:min data))
            max-s (fmt (:max data))
            latest-s (fmt (:latest data))
            toggle-mode (fn []
                          (when can-delta?
                            (set-mode
                             (if (= eff-mode :delta) :values :delta))))]
        (d/div
         {:class "sparkline"
          :role "img"
          :aria-label (str (if (= eff-mode :delta)
                             "Numeric delta trend: min "
                             "Numeric trend: min ")
                           min-s
                           ", max " max-s
                           ", latest " latest-s)}
         (when can-delta?
           (d/div
            {:class "sparkline-mode-toggle"}
            (d/button
             {:type "button"
              :class (str "sparkline-mode-btn"
                          (when (= eff-mode :values) " active"))
              :aria-pressed (= eff-mode :values)
              :on-click (fn [] (set-mode :values))}
             "Values")
            (d/button
             {:type "button"
              :class (str "sparkline-mode-btn"
                          (when (= eff-mode :delta) " active"))
              :aria-pressed (= eff-mode :delta)
              :on-click (fn [] (set-mode :delta))}
             "Delta")))
         (d/svg
          {:class (str "sparkline-svg"
                       (when can-delta? " sparkline-svg-clickable"))
           :viewBox "0 0 240 44"
           :preserveAspectRatio "none"
           :title (when can-delta? "Click to toggle Values / Delta")
           :on-click toggle-mode}
          (when (and (= eff-mode :delta) (some? (:zero-y data)))
            (d/line {:class "sparkline-zero"
                     :x1 0
                     :x2 240
                     :y1 (:zero-y data)
                     :y2 (:zero-y data)}))
          (d/polyline {:class "sparkline-line"
                       :points points-str})
          (d/circle {:class "sparkline-dot"
                     :cx (:x last-pt)
                     :cy (:y last-pt)
                     :r 2.5}))
         (d/div
          {:class "sparkline-labels"}
          (d/span (str "min " min-s))
          (d/span (str "max " max-s))
          (d/span (str "latest " latest-s))))))))

(defnc entries-by-key-view
  [{:keys [entries
           initial-expanded-key
           on-edit
           on-delete
           on-add-for-key
           now-fn
           tick-ms
           page-size]}]
  (let [eff-page-size (or page-size default-page-size)
        [expanded-keys set-expanded-keys]
        (hooks/use-state (if initial-expanded-key
                           #{initial-expanded-key}
                           #{}))
        [group-limits set-group-limits] (hooks/use-state {})
        [active-item-key set-active-item-key] (hooks/use-state nil)
        groups (hooks/use-memo
                [entries]
                (core/group-entries-by-key entries))]
    (d/div
     {:class "card"}
     (if (empty? groups)
       (d/p {:class "entries-empty-notice"}
            "No keyed journal entries recorded yet.")
       (for [{:keys [key] group-entries :entries} groups]
         (let [expanded? (contains? expanded-keys key)]
           (d/div
            {:key key :class "key-group"}
            (d/div
             {:class "key-group-header-row"}
             (d/button
              {:type "button"
               :class "key-group-header"
               :aria-expanded (boolean expanded?)
               :on-click (fn []
                           (set-expanded-keys
                            (if expanded?
                              (disj expanded-keys key)
                              (conj expanded-keys key))))}
              (d/span
               {:class "key-group-title"}
               (d/span {:class "key-group-chevron"}
                       (if expanded?
                         chevron-down-symbol
                         chevron-right-symbol))
               (d/span {:class "key-group-name"} key))
              (d/span {:class "badge"} (str (count group-entries))))
             (d/button
              {:type "button"
               :class "btn btn-secondary btn-small key-group-add-btn"
               :aria-label (str "New entry with " key)
               :title (str "New entry with " key)
               :on-click (fn [] (when on-add-for-key (on-add-for-key key)))}
              "+"))
            (when expanded?
              (let [latest (first group-entries)
                    limit (get group-limits key eff-page-size)
                    visible-entries (vec (take limit group-entries))
                    iv-stats (core/interval-stats group-entries)
                    num-pts (core/numeric-series group-entries key)
                    sparkline-pts (core/numeric-series visible-entries key)
                    tw-avg (core/time-weighted-average num-pts)
                    rate-per-sec (core/rate-of-change-per-second num-pts)
                    rate-span (when (>= (count num-pts) 2)
                                (core/elapsed-seconds-between
                                 (:timestamp (first num-pts))
                                 (:timestamp (last num-pts))))
                    rate-label (when (and rate-per-sec
                                          rate-span
                                          (pos? rate-span))
                                 (core/format-rate-of-change
                                  rate-per-sec
                                  rate-span))]
                (d/div
                 {:class "key-group-entries"}
                 (when (or iv-stats tw-avg rate-label)
                   (d/div
                    {:class "key-group-since-latest"}
                    (when iv-stats
                      (d/span {:class "entry-elapsed"}
                              (str "median "
                                   (core/format-elapsed-duration
                                    (:median iv-stats)))))
                    (when (and iv-stats (> (:count iv-stats) 1))
                      (d/span {:class "entry-elapsed"}
                              (str (core/format-elapsed-duration
                                    (:min iv-stats))
                                   "\u2013"
                                   (core/format-elapsed-duration
                                    (:max iv-stats)))))
                    (when tw-avg
                      (d/span {:class "entry-elapsed"}
                              (str "avg " (core/format-number tw-avg))))
                    (when rate-label
                      (d/span {:class "entry-elapsed"} rate-label))))
                 ($ activity-strip {:entries group-entries :now-fn now-fn})
                 ($ numeric-sparkline {:points sparkline-pts})
                 (when latest
                   ($ since-latest-divider
                      {:key (str key "-since-latest")
                       :latest-timestamp (:timestamp latest)
                       :now-fn now-fn
                       :tick-ms tick-ms}))
                 (let [pairs (take limit
                                   (map vector
                                        group-entries
                                        (concat (rest group-entries) [nil])))
                       remaining (- (count group-entries) (count pairs))]
                   (d/div
                    (mapcat
                     (fn [[entry prev-entry]]
                       (let [elapsed
                             (when prev-entry
                               (when-let [secs (core/elapsed-seconds-between
                                                (:timestamp prev-entry)
                                                (:timestamp entry))]
                                 (core/format-elapsed-duration secs)))
                             cur-val (core/entry-numeric-value entry key)
                             prev-val (when prev-entry
                                        (core/entry-numeric-value
                                         prev-entry key))
                             value-delta
                             (when (and (some? cur-val) (some? prev-val))
                               (core/format-signed-delta (- cur-val prev-val)))
                             item-key (str key "-" (:id entry))
                             item ($ entry-list-item
                                     {:key item-key
                                      :entry entry
                                      :actions-visible?
                                      (= active-item-key item-key)
                                      :on-toggle-actions
                                      (fn [_]
                                        (set-active-item-key
                                         (if (= active-item-key item-key)
                                           nil
                                           item-key)))
                                      :on-edit on-edit
                                      :on-delete on-delete})]
                         (if (or elapsed value-delta)
                           [item
                            ($ entry-gap-divider
                               {:key (str key "-" (:id entry) "-gap")
                                :elapsed-label elapsed
                                :value-delta-label value-delta})]
                           [item])))
                     pairs)
                    ($ load-more-controls
                       {:remaining remaining
                        :on-show-more (fn []
                                        (set-group-limits
                                         (assoc group-limits
                                                key
                                                (+ limit eff-page-size))))
                        :on-show-all (fn []
                                       (set-group-limits
                                        (assoc group-limits
                                               key
                                               (count group-entries))))})))))))))))))

(ns structured-data-logger.dashboard
  (:require [helix.core :refer [defnc $]]
            [helix.hooks :as hooks]
            [helix.dom :as d]
            [cljs.pprint :as pp]
            [structured-data-logger.core :as core]
            [structured-data-logger.localstorage :as ls]))

(def starter-scripts
  {"Counts by Key"
   "(frequencies (keep #(get-in % [:data :food]) entries))"

   "Numeric Average & StdDev"
   "(let [vals (keep #(get-in % [:data :mileage]) entries)]
  {:count (count vals)
   :average (average vals)
   :stddev (stddev vals)})"

   "Time Between Entries (Seconds)"
   "(let [diffs (intervals entries)]
  {:intervals diffs
   :average-interval-sec (average diffs)})"

   "Recent Window (Last 7 Days)"
   "(filter (fn [e]
             (try
               (let [inst (t/instant (:timestamp e))]
                 (t/> inst (t/- (t/now) (t/new-duration 7 :days))))
               (catch :default _ false)))
           entries)"

   "Bar Chart Data"
   "(let [freqs (frequencies (keep #(get-in % [:data :pills]) entries))]
  {:chart-type :bar
   :data freqs})"})

(defnc bar-chart [{:keys [data]}]
  (let [entries (seq data)
        max-val (if entries (apply max (map second entries)) 1)]
    (d/div
     {:class "card"}
     (d/h4 {:class "card-title"} "Chart Visualization")
     (for [[lbl val] entries]
       (let [num-val (js/Number val)
             pct (if (pos? max-val) (* 100 (/ num-val max-val)) 0)]
         (d/div
          {:key (str lbl) :class "bar-chart-row"}
          (d/span {:class "bar-chart-label"} (str lbl))
          (d/div
           {:class "bar-chart-bar-container"}
           (d/div {:class "bar-chart-bar"
                   :style {:width (str pct "%")}}))
          (d/span {:class "bar-chart-val"
                   :title (str num-val)}
                  (if (js/Number.isFinite num-val)
                    (core/format-number num-val)
                    (str num-val)))))))))

(defnc dashboard-view [{:keys [entries]}]
  (let [saved-code (or (ls/get-item :dashboard-code)
                       (get starter-scripts "Counts by Key"))
        [code set-code] (hooks/use-state saved-code)
        [eval-out set-eval-out] (hooks/use-state nil)
        [chart-data set-chart-data] (hooks/use-state nil)
        run-code
        (fn [src]
          (let [res (core/eval-sci src {:entries entries})]
            (set-eval-out res)
            (if-let [r (:result res)]
              (if (and (map? r) (= :bar (:chart-type r)))
                (set-chart-data (:data r))
                (if (and (map? r) (every? number? (vals r)))
                  (set-chart-data r)
                  (set-chart-data nil)))
              (set-chart-data nil))))]

    (hooks/use-effect
     [entries]
     (run-code code))

    (d/div
     {:class "card"}
     (d/h3 {:class "card-title"} "SCI Analytics Dashboard")
     (d/div
      {:class "form-group"}
      (d/label "Starter Scripts")
      (d/select
       {:on-change
        (fn [e]
          (let [v (.. e -target -value)
                script (get starter-scripts v)]
            (when script
              (set-code script)
              (ls/set-item! :dashboard-code script)
              (run-code script))))}
       (for [k (keys starter-scripts)]
         (d/option {:key k :value k} k))))

     (d/div
      {:class "form-group"}
      (d/label "Clojure Code (SCI)")
      (d/textarea
       {:class "code-editor"
        :value code
        :rows 5
        :on-change
        (fn [e]
          (let [v (.. e -target -value)]
            (set-code v)
            (ls/set-item! :dashboard-code v)))}))

     (d/button
      {:class "btn btn-primary"
       :on-click #(run-code code)}
      "Run Code")

     (when chart-data
       ($ bar-chart {:data chart-data}))

     (when eval-out
       (d/div
        {:class "eval-result"}
        (if-let [err (:error eval-out)]
          (d/span {:class "error-text"} (str "Error: " err))
          (with-out-str (pp/pprint (:result eval-out)))))))))

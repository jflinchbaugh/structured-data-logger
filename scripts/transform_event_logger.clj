(ns transform-event-logger
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.data.json :as json])
  (:import [java.time LocalDateTime ZoneId]))

(def ^:private ny-zone (ZoneId/of "America/New_York"))

(defn local-dt->utc-iso
  "Convert a local ISO-8601 datetime string (America/New_York) to UTC."
  [dt-str]
  (-> (LocalDateTime/parse dt-str)
      (.atZone ny-zone)
      .toInstant
      .toString))

(defn build-operations
  "Transform categories from event-logger.edn into sync put operations."
  [categories]
  (let [seen (atom {})]
    (vec
     (for [{:keys [id events]} categories
           {:keys [date-time note]} events]
       (let [base-id (str "event-logger-" id "-" date-time)
             n (get (swap! seen update base-id (fnil inc 0)) base-id)
             entry-id (if (= n 1) base-id (str base-id "-" n))
             desc (or note "")
             data-val desc]
         {:client-tx-id (str "import-" entry-id)
          :op "put"
          :entry {:id entry-id
                  :timestamp (local-dt->utc-iso date-time)
                  :description desc
                  :data {id data-val}}})))))

(defn -main
  [& args]
  (let [input-path (or (first args) "/home/john/event-logger.edn")
        output-path (or (second args) "event-logger-sync.json")
        edn-data (edn/read-string (slurp input-path))
        categories (:categories edn-data)
        ops (build-operations categories)
        payload {:since-tx-id 0 :operations ops}]
    (spit output-path (json/write-str payload))
    (println (format "Transformed %d categories, %d operations -> %s"
                     (count categories)
                     (count ops)
                     output-path))))

(apply -main *command-line-args*)

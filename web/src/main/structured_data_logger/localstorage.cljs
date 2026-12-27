(ns structured-data-logger.localstorage
  (:require [cljs.reader :as reader]))

(defn get-item
  [k]
  (try
    (when-let [v (.getItem js/localStorage (str k))]
      (reader/read-string v))
    (catch :default _ nil)))

(defn set-item!
  [k v]
  (try
    (.setItem js/localStorage (str k) (pr-str v))
    {:ok true}
    (catch :default e
      {:ok false
       :error (or (.-message e) (str e))})))

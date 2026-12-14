(ns node
  (:require [cljs.test :as test]
            [structured-data-logger.core-test]
            [structured-data-logger.geolocation-test]
            [structured-data-logger.dashboard-test]
            [structured-data-logger.entry-form-test]
            [structured-data-logger.entries-view-test]
            [structured-data-logger.ui-test]))

(defn main []
  (test/run-all-tests #".*-test$"))

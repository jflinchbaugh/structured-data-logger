(ns structured-data-logger.dashboard-test
  (:require [cljs.test :refer [deftest is testing]]
            [structured-data-logger.core :as core]
            [structured-data-logger.dashboard :as dashboard]))

(deftest starter-scripts-validation-test
  (testing "t namespace is available in SCI evaluation"
    (let [res (core/eval-sci "(t/now)" {})]
      (is (nil? (:error res)))
      (is (some? (:result res))))
    (let [res (core/eval-sci "(t/new-duration 7 :days)" {})]
      (is (nil? (:error res)))
      (is (some? (:result res))))
    (let [res (core/eval-sci "(t/- (t/now) (t/new-duration 7 :days))" {})]
      (is (nil? (:error res)))
      (is (some? (:result res))))
    (let [sample [{:timestamp (core/now-iso-str)}]
          res (core/eval-sci
               (str "(let [inst (t/instant (:timestamp (first entries)))]"
                    "  (t/> inst (t/- (t/now) (t/new-duration 7 :days))))")
               {:entries sample})]
      (is (nil? (:error res)))
      (is (= true (:result res)))))
  (let [sample-entries [{:id "1"
                         :timestamp (core/now-iso-str)
                         :description "Breakfast"
                         :data {:food "oatmeal"
                                :mileage 15
                                :pills "aspirin"}}
                        {:id "2"
                         :timestamp (core/now-iso-str)
                         :description "Lunch"
                         :data {:food "salad"
                                :mileage 25
                                :pills "vitamin"}}]]
    (doseq [[script-name script] dashboard/starter-scripts]
      (testing (str "starter script: " script-name)
        (let [res (core/eval-sci script {:entries sample-entries})]
          (is (nil? (:error res))
              (str script-name " failed with error: " (:error res)))
          (is (some? (:result res))
              (str script-name " returned nil result"))
          (when (= script-name "Recent Window (Last 7 Days)")
            (is (= 2 (count (:result res)))
                "Recent Window should match current entries")))))))

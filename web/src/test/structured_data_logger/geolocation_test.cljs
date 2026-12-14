(ns structured-data-logger.geolocation-test
  (:require [cljs.test :refer [deftest is testing]]
            [structured-data-logger.geolocation :as geo]))

(deftest get-browser-geolocation-test
  (testing (str "get-browser-geolocation falls back to low-accuracy "
                "wifi/network when high accuracy fails")
    (let [calls (atom [])
          mock-nav #js {:geolocation
                        #js {:getCurrentPosition
                             (fn [cb err-cb opts]
                               (let [high? (.-enableHighAccuracy opts)]
                                 (swap! calls conj high?)
                                 (if high?
                                   (err-cb
                                    #js {:code 2
                                         :message "Position unavailable"})
                                   (cb #js {:coords
                                            #js {:latitude 37.7749
                                                 :longitude -122.4194}}))))}}
          result (atom nil)]
      (geo/get-browser-geolocation mock-nav #(reset! result %) (fn [_]))
      (is (= [true false] @calls))
      (is (= "37.774900, -122.419400" @result)))))

(ns structured-data-logger.test-support
  (:require ["jsdom" :refer [JSDOM]]))

(defonce ^:private _init-jsdom
  (let [dom (JSDOM. "<!DOCTYPE html><html><body></body></html>"
                    #js {:url "http://localhost/"})]
    (js/goog.object.set js/goog.global "window" (.-window dom))
    (js/goog.object.set js/goog.global "document" (.. dom -window -document))
    (js/goog.object.set js/goog.global "localStorage"
                        (.. dom -window -localStorage))
    (js/Object.defineProperty
     js/goog.global "navigator"
     #js {:value (.. dom -window -navigator)
          :configurable true
          :writable true})))

(ns structured-data-logger.geolocation
  (:require [clojure.string :as str]
            [taoensso.telemere :as tel]
            [structured-data-logger.core :as core]))

(def gps-symbol "\u2316")

(defn get-browser-geolocation
  "Retrieves current GPS coordinates as formatted 'lat, lon' string using
   navigator.geolocation. Falls back to low-accuracy network/wi-fi positioning
   if high-accuracy GPS fails or times out."
  ([on-success on-error]
   (get-browser-geolocation (when (exists? js/navigator) js/navigator)
                            on-success
                            on-error))
  ([nav on-success on-error]
   (let [nav-obj (or nav (when (exists? js/navigator) js/navigator))
         geo (when nav-obj (.-geolocation nav-obj))
         is-secure? (when (exists? js/window) (.-isSecureContext js/window))
         proto (when (exists? js/location) (.-protocol js/location))
         host (when (exists? js/location) (.-host js/location))]
     (tel/log! :info
               (str "[GPS] Initiating geolocation lookup... "
                    {:has-navigator (boolean nav-obj)
                     :has-geolocation (boolean geo)
                     :is-secure-context is-secure?
                     :protocol proto
                     :host host}))
     (if geo
       (let [handle-success
             (fn [pos accuracy-label]
               (let [coords (.-coords pos)
                     lat (.-latitude coords)
                     lon (.-longitude coords)
                     acc (.-accuracy coords)]
                 (tel/log! :info
                           (str "[GPS] Success via " accuracy-label ": "
                                {:lat lat :lon lon :accuracy-meters acc}))
                 (if-let [formatted (core/format-coordinates lat lon)]
                   (when on-success (on-success formatted))
                   (do
                     (tel/log! :warn
                               (str "[GPS] Invalid coordinate values: "
                                    lat " " lon))
                     (when on-error
                       (on-error "Invalid coordinates received."))))))
             try-low-accuracy
             (fn [original-err]
               (tel/log! :warn
                         (str "[GPS] High accuracy failed, falling back to "
                              "low accuracy (Wi-Fi/network): "
                              {:code (.-code original-err)
                               :message (.-message original-err)}))
               (let [low-opts #js {:enableHighAccuracy false
                                   :timeout 15000
                                   :maximumAge 120000}]
                 (.getCurrentPosition
                  geo
                  (fn [pos]
                    (handle-success pos "low-accuracy (Wi-Fi/network)"))
                  (fn [err]
                    (let [code (.-code err)
                          raw-msg (.-message err)]
                      (tel/log! :error
                                (str "[GPS] Low-accuracy lookup also failed: "
                                     {:code code :message raw-msg}))
                      (let [msg (cond
                                  (= code 1)
                                  "Location permission denied."

                                  (= code 2)
                                  (str "Location unavailable: "
                                       (if (str/blank? raw-msg)
                                         "Wi-Fi/network lookup failed."
                                         raw-msg))

                                  (= code 3)
                                  "Location request timed out."

                                  :else
                                  (or raw-msg
                                      (.-message original-err)
                                      "Could not retrieve location."))]
                        (when on-error (on-error msg)))))
                  low-opts)))
             high-opts #js {:enableHighAccuracy true
                            :timeout 8000
                            :maximumAge 60000}]
         (.getCurrentPosition
          geo
          (fn [pos] (handle-success pos "high-accuracy (GPS)"))
          (fn [err]
            (let [code (.-code err)
                  raw-msg (.-message err)]
              (tel/log! :warn
                        (str "[GPS] High-accuracy attempt error: "
                             {:code code :message raw-msg}))
              (if (= code 1)
                (do
                  (tel/log! :error
                            "[GPS] Permission denied by user or browser.")
                  (when on-error (on-error "Location permission denied.")))
                (try-low-accuracy err))))
          high-opts))
       (let [diag (str "Geolocation is not supported by your browser."
                       (when (false? is-secure?)
                         (str " (Note: Insecure HTTP detected on "
                              proto "//" host
                              ". Modern browsers disable geolocation unless "
                              "on HTTPS or localhost)")))]
         (tel/log! :error
                   (str "[GPS] Geolocation unavailable: "
                        {:navigator (boolean nav-obj)
                         :geolocation (boolean geo)
                         :is-secure-context is-secure?
                         :origin (str proto "//" host)}))
         (when on-error (on-error diag)))))))

(ns structured-data-logger.ui
  (:require [helix.core :refer [defnc $]]
            [helix.hooks :as hooks]
            [helix.dom :as d]
            [clojure.string :as str]
            [taoensso.telemere :as tel]
            [cljs.pprint :as pp]
            [cljs-http.client :as http]
            [cljs.core.async :refer [go <!]]
            [structured-data-logger.core :as core]
            [structured-data-logger.localstorage :as ls]
            [structured-data-logger.version :as version]))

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

(defn parse-val
  "recognize and parse a string as an integer or as a float"
  [v]
  (let [trimmed (str/trim (str v))]
    (cond
      (re-matches #"^-?\d+$" trimmed) (js/parseInt trimmed 10)
      (re-matches #"^-?\d+\.\d+$" trimmed) (js/parseFloat trimmed)
      :else trimmed)))

(defn format-kv
  "Formats a key and value for display. When a key doesn't have a value,
   does not show the ':'."
  [k v]
  (let [k-str (name k)
        v-str (when (some? v) (str v))]
    (if (or (nil? v-str) (str/blank? v-str))
      k-str
      (str k-str ": " v-str))))

(def close-symbol "\u2715")
(def gps-symbol "\u2316")
(def chevron-right-symbol "\u25B8")
(def chevron-down-symbol "\u25BE")
(def sun-symbol "\u2600")
(def moon-symbol "\u263E")
(def auto-theme-symbol "\u25D0")

(defn system-prefers-dark?
  "Returns true if the browser/OS prefers dark color scheme."
  []
  (boolean
   (and (exists? js/window)
        (fn? (.-matchMedia js/window))
        (.-matches (.matchMedia js/window "(prefers-color-scheme: dark)")))))

(defn apply-theme!
  "Applies the resolved theme ('light' or 'dark') to documentElement."
  ([theme]
   (apply-theme! theme (system-prefers-dark?)))
  ([theme prefers-dark?]
   (when (and (exists? js/document) (.-documentElement js/document))
     (.setAttribute (.-documentElement js/document)
                    "data-theme"
                    (name (core/resolve-theme theme prefers-dark?))))))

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
             (d/span {:class "location-icon"} gps-symbol)
             " "
             display-text))
      (d/span (format-kv k v)))))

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
          (d/span {:class "bar-chart-val"} (str num-val))))))))

(def ^:private typing-input-types
  #{"insertText"
    "deleteContentBackward"
    "deleteContentForward"
    "deleteWordBackward"
    "deleteWordForward"
    "insertCompositionText"})

(defn- datalist-selection-event?
  "Determines if an input event originates from selecting an option from a
   datalist rather than typing."
  [^js e]
  (let [^js ne (or (.-nativeEvent e) e)
        input-type (.-inputType ne)]
    (cond
      (contains? typing-input-types input-type) false
      (or (nil? input-type)
          (= input-type "")
          (= input-type "insertReplacementText")) true
      :else false)))

(defnc entry-kv-row
  [{:keys [idx item all-entries navigator-obj on-change on-remove]}]
  (let [row-vals (if (str/blank? (:key item))
                   []
                   (core/all-known-values all-entries (:key item)))
        dl-id (str "row-vals-dl-" idx)
        val-input-ref (hooks/use-ref nil)
        [locating? set-locating?] (hooks/use-state false)
        handle-get-gps
        (fn []
          (set-locating? true)
          (get-browser-geolocation
           navigator-obj
           (fn [coords-str]
             (set-locating? false)
             (when (str/blank? (:key item))
               (on-change idx :key "location"))
             (on-change idx :val coords-str))
           (fn [err-msg]
             (set-locating? false)
             (if (exists? js/alert)
               (js/alert (str "GPS error: " err-msg))
               (tel/log! :warn (str "GPS error: " err-msg))))))]
    (d/div
     {:class "kv-pair"}
     (d/input {:value (:key item)
               :placeholder "key-name"
               :list "known-keys-datalist"
               :auto-capitalize "none"
               :auto-correct "off"
               :spell-check false
               :on-change
               (fn [e]
                 (let [v (core/format-key-input (.. e -target -value))]
                   (on-change idx :key v)))
               :on-input
               (fn [e]
                 (let [v (core/format-key-input (.. e -target -value))
                       known? (contains?
                               (set (core/all-known-keys all-entries))
                               v)]
                   (when (and (datalist-selection-event? e)
                              (not (str/blank? v))
                              known?
                              (.-current val-input-ref))
                     (.focus (.-current val-input-ref)))))})
     (d/input {:ref val-input-ref
               :value (:val item)
               :placeholder "Value"
               :list dl-id
               :on-change
               (fn [e]
                 (let [v (.. e -target -value)]
                   (on-change idx :val v)))})
     (d/datalist
      {:id dl-id}
      (for [v row-vals]
        (d/option {:key (str "rv-" idx "-" v) :value v})))
     (d/button {:type "button"
                :class "btn btn-secondary btn-small btn-gps"
                :title "Use current GPS location"
                :disabled locating?
                :on-click handle-get-gps}
               (if locating? "..." gps-symbol))
     (d/button {:type "button"
                :class "btn btn-danger btn-small"
                :on-click #(on-remove idx)}
               close-symbol))))

(defn chip-scale-class
  "Returns CSS class name scaling from chip-scale-1 (largest) down to
  chip-scale-5 (smallest) based on 0-based idx and total count."
  [idx total]
  (let [tier (if (<= total 1)
               1
               (inc (min 4 (int (Math/round (* (/ (double idx)
                                                  (dec total))
                                               4))))))]
    (str "chip-scale-" tier)))

(defnc entry-add-field [{:keys [all-entries
                              new-key-name
                              set-new-key-name
                              new-key-val
                              set-new-key-val
                              navigator-obj
                              auto-focus-val?
                              on-add]}]
  (let [blended-k (core/blended-keys all-entries)
        val-input-ref (hooks/use-ref nil)
        focus-val-input (fn []
                          (when (.-current val-input-ref)
                            (.focus (.-current val-input-ref))))
        _ (hooks/use-effect
           [auto-focus-val?]
           (when auto-focus-val?
             (focus-val-input)))
        [locating? set-locating?] (hooks/use-state false)
        handle-get-gps
        (fn []
          (set-locating? true)
          (get-browser-geolocation
           navigator-obj
           (fn [coords-str]
             (set-locating? false)
             (when (str/blank? new-key-name)
               (set-new-key-name "location"))
             (set-new-key-val coords-str))
           (fn [err-msg]
             (set-locating? false)
             (if (exists? js/alert)
               (js/alert (str "GPS error: " err-msg))
               (tel/log! :warn (str "GPS error: " err-msg))))))]
    (d/div
     {:class "form-group add-field-group"}
     (d/label "Add Field")
     (d/div
      {:class "kv-pair"}
      (d/input {:placeholder "Key name (e.g. pills, mileage)"
                :value new-key-name
                :list "known-keys-datalist"
                :auto-capitalize "none"
                :auto-correct "off"
                :spell-check false
                :on-change (fn [e]
                             (set-new-key-name
                              (core/format-key-input (.. e -target -value))))
                :on-input
                (fn [e]
                  (let [v (core/format-key-input (.. e -target -value))
                        known? (contains?
                                (set (core/all-known-keys all-entries))
                                v)]
                    (when (and (datalist-selection-event? e)
                               (not (str/blank? v))
                               known?
                               (.-current val-input-ref))
                      (.focus (.-current val-input-ref)))))})
      (d/input {:ref val-input-ref
                :placeholder "Value (numeric, text)"
                :value new-key-val
                :list "new-key-values-datalist"
                :on-change (fn [e]
                             (set-new-key-val (.. e -target -value)))})
      (d/button
       {:type "button"
        :class "btn btn-secondary btn-small btn-gps"
        :title "Use current GPS location"
        :disabled locating?
        :on-click handle-get-gps}
       (if locating? "..." gps-symbol))
      (d/button
       {:class "btn btn-secondary"
        :on-click on-add}
       "+ Add"))

     (when (seq blended-k)
       (let [suggested (vec (take 20 blended-k))
             total (count suggested)]
         (d/div
          (d/span {:class "field-suggestion-label"}
                  "Suggested keys:")
          (d/div
           {:class "chip-row suggested-keys"}
           (for [[idx k] (map-indexed vector suggested)]
             (let [k-str (core/to-kebab-case (name k))
                   scale-cls (chip-scale-class idx total)]
               (d/span {:key (str "key-" k)
                        :class (str "chip " scale-cls)
                        :on-click (fn []
                                    (set-new-key-name k-str)
                                    (focus-val-input))}
                       k-str)))))))

     (when (not (str/blank? new-key-name))
       (let [kw (keyword (str/trim new-key-name))
             common-v (core/common-values all-entries kw)]
         (when (seq common-v)
           (d/div
            {:class "common-values-container"}
            (d/span {:class "field-suggestion-label"}
                    (str "Common values for '" (name kw) "':"))
            (d/div
             {:class "chip-row"}
             (for [v (take 6 common-v)]
               (d/span {:key (str "val-" v)
                        :class "chip"
                        :on-click #(set-new-key-val (str v))}
                       (str v)))))))))))


(defnc entry-form
  [{:keys [on-save on-cancel initial-entry initial-key all-entries]}]
  (let [[timestamp set-timestamp]
        (hooks/use-state
         (core/to-local-datetime-input (:timestamp initial-entry)))
        [description set-description]
        (hooks/use-state (or (:description initial-entry) ""))
        [kv-list set-kv-list]
        (hooks/use-state
         (vec (for [[k v] (:data initial-entry)]
                {:key (name k) :val (str v)})))
        [new-key-name set-new-key-name] (hooks/use-state (or initial-key ""))
        [new-key-val set-new-key-val] (hooks/use-state "")
        [error-msg set-error-msg] (hooks/use-state nil)
        all-k (core/all-known-keys all-entries)
        new-key-vals (if (str/blank? new-key-name)
                       []
                       (core/all-known-values all-entries new-key-name))
        handle-kv-change
        (fn [idx field val]
          (set-kv-list (assoc-in kv-list [idx field] val)))
        handle-kv-remove
        (fn [idx]
          (set-kv-list (vec (concat (subvec kv-list 0 idx)
                                    (subvec kv-list (inc idx))))))
        handle-add-pair
        (fn []
          (when (not (str/blank? new-key-name))
            (set-kv-list (conj kv-list {:key (core/to-kebab-case new-key-name)
                                        :val (str/trim new-key-val)}))
            (set-new-key-name "")
            (set-new-key-val "")))
        handle-save
        (fn []
          (let [pending-pair (when (not (str/blank? new-key-name))
                               {:key (core/to-kebab-case new-key-name)
                                :val (str/trim new-key-val)})
                effective-kv (if pending-pair
                               (conj kv-list pending-pair)
                               kv-list)
                data-map (into {}
                               (for [{:keys [key val]} effective-kv
                                     :let [k-str (core/to-kebab-case key)]
                                     :when (not (str/blank? k-str))]
                                 [(keyword k-str) (parse-val val)]))
                desc (str/trim (or description ""))]
            (if (and (str/blank? desc) (empty? data-map))
              (set-error-msg
               "Please provide a description or at least one field.")
              (let [entry (core/create-entry
                           {:id (:id initial-entry)
                            :timestamp
                            (core/from-local-datetime-input timestamp)
                            :description desc
                            :data data-map})]
                (set-error-msg nil)
                (on-save entry)))))]

    (d/div
     {:class "card"}
     (d/div
      {:class "card-header-row"}
      (d/h3 {:class "card-title card-title-inline"}
            (if initial-entry "Edit Journal Entry" "New Journal Entry"))
      (d/button
       {:class "btn btn-primary"
        :on-click handle-save}
       "Save Entry"))

     (d/datalist
      {:id "known-keys-datalist"}
      (for [k all-k]
        (d/option {:key (str "opt-k-" k) :value k})))

     (d/datalist
      {:id "new-key-values-datalist"}
      (for [v new-key-vals]
        (d/option {:key (str "opt-v-" v) :value v})))

     (d/div
      {:class "form-group"}
      (d/label "Timestamp")
      (d/input {:type "datetime-local"
                :step "1"
                :value timestamp
                :on-change (fn [e]
                             (set-timestamp (.. e -target -value)))}))

     (d/div
      {:class "form-group"}
      (d/label "Description")
      (d/textarea {:rows 5
                   :placeholder "e.g. Morning vitamins, jogged 3 miles"
                   :value description
                   :on-change (fn [e]
                                (set-description (.. e -target -value)))}))

     (d/div
      {:class "form-group"}
      (d/label "Current Key:Value Pairs")
      (if (empty? kv-list)
        (d/p {:class "field-empty-notice"}
             "No extra fields yet.")
        (for [[idx item] (map-indexed vector kv-list)]
          ($ entry-kv-row
             {:key (str idx)
              :idx idx
              :item item
              :all-entries all-entries
              :on-change handle-kv-change
              :on-remove handle-kv-remove}))))

     ($ entry-add-field
        {:all-entries all-entries
         :new-key-name new-key-name
         :set-new-key-name set-new-key-name
         :new-key-val new-key-val
         :set-new-key-val set-new-key-val
         :auto-focus-val? (boolean
                           (and initial-key
                                (not (str/blank? initial-key))))
         :on-add handle-add-pair})

     (when error-msg
       (d/div {:class "form-error"}
              error-msg)))))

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

(defnc settings-view
  [{:keys [config
           pending-ops
           default-tab
           on-change-default-tab
           on-save-config
           on-register
           on-sync
           sync-status]}]
  (let [[user-id set-user-id]
        (hooks/use-state (or (:user-id config) ""))
        [username set-username]
        (hooks/use-state (or (:username config) ""))
        [password set-password]
        (hooks/use-state (or (:password config) ""))
        pending-count (count (or pending-ops []))
        dirty? (core/sync-settings-dirty? config {:user-id user-id
                                                  :username username
                                                  :password password})]

    (d/div
     {:class "card"}
     (d/div
      {:class "settings-section"}
      (d/div
       {:class "card-header-row"}
       (d/h4 {:class "settings-section-title"} "Login & Sync")
       (if (pos? pending-count)
         (d/span {:class "badge badge-unsynced"}
                 (str pending-count " unsynced"))
         (d/span {:class "badge badge-synced"}
                 "Synced")))
      (d/div
       {:class "form-group"}
       (d/label "Sync ID / Device ID")
       (d/input {:value user-id
                 :placeholder "e.g. my-device"
                 :on-change (fn [e]
                              (set-user-id (.. e -target -value)))}))

      (d/div
       {:class "form-group"}
       (d/label "Email Address (Username)")
       (d/input {:type "email"
                 :value username
                 :placeholder "user@example.com"
                 :on-change (fn [e]
                              (set-username (.. e -target -value)))}))

      (d/div
       {:class "form-group"}
       (d/label "Password")
       (d/input {:type "password"
                 :value password
                 :placeholder "Password"
                 :on-change (fn [e]
                              (set-password (.. e -target -value)))}))

      (d/div
       {:class "settings-actions"}
       (d/button
        {:class (str "btn btn-primary" (when dirty? " btn-highlight"))
         :on-click
         (fn []
           (let [new-cfg {:user-id user-id
                          :username username
                          :password password}]
             (on-save-config new-cfg)))}
        (if dirty? "Save Settings *" "Save Settings"))

       (d/button
        {:class "btn btn-secondary"
         :disabled dirty?
         :title (when dirty? "Save settings before registering")
         :on-click
         (fn []
           (let [cfg {:user-id user-id
                      :username username
                      :password password}]
             (on-register cfg)))}
        "Register Account")

       (d/button
        {:class "btn btn-secondary"
         :disabled dirty?
         :title (when dirty? "Save settings before syncing")
         :on-click #(when on-sync (on-sync "Syncing with backend..."))}
        "Sync Now"))

      (when sync-status
        (d/div {:class "sync-status-msg"}
               sync-status)))

     (d/div
      {:class "settings-section"}
      (d/h4 {:class "settings-section-title"} "App Settings")
      (d/div
       {:class "form-group"}
       (d/label {:html-for "default-tab-select"} "Default Tab")
       (d/select
        {:id "default-tab-select"
         :value (name (core/normalize-default-tab default-tab))
         :on-change
         (fn [e]
           (when on-change-default-tab
             (on-change-default-tab (keyword (.. e -target -value)))))}
        (d/option {:value "entries"} "Entries")
        (d/option {:value "keys"} "Keys")
        (d/option {:value "new"} "+ New")
        (d/option {:value "dashboard"} "Dashboard")
        (d/option {:value "settings"} "Sync / Settings"))))

     (d/div {:class "build-info"}
            (str "Build: " version/build-date)))))

(defn current-window-tab
  "Reads the active tab from window.location.hash."
  ([] (current-window-tab :entries))
  ([default-tab]
   (if (exists? js/window)
     (core/hash->tab (.-hash (.-location js/window)) default-tab)
     (core/normalize-default-tab default-tab))))

(defn set-window-hash!
  "Updates window.location.hash to reflect the active tab."
  [tab]
  (when (exists? js/window)
    (let [h (core/tab->hash tab)]
      (when (not= (.-hash (.-location js/window)) h)
        (set! (.-hash (.-location js/window)) h)))))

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

(defnc entry-list-item
  [{:keys [entry on-edit on-delete]}]
  (let [[confirming-delete? set-confirming-delete!] (hooks/use-state false)
        delete-btn-ref (hooks/use-ref nil)]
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
     {:class "entry-list-item"}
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
       (if confirming-delete? "Really?" "Delete"))))))


(defnc entries-list-view
  [{:keys [entries on-edit on-delete]}]
  (let [[selected-keys set-selected-keys] (hooks/use-state #{})
        [filters-expanded? set-filters-expanded!] (hooks/use-state false)
        clean-entries (core/sort-entries-descending entries)
        all-k (mapv name (core/blended-keys clean-entries))
        filtered-entries (core/filter-entries-by-keys
                          clean-entries
                          selected-keys)]
    (d/div
     {:class "card"}
     (when (seq all-k)
       (d/div
        {:class "entry-filter-bar"}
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
           (d/span {:class "badge"} (str (count selected-keys)))))
        (when filters-expanded?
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
                k-str)))))))
     (if (empty? clean-entries)
       (d/p {:class "entries-empty-notice"}
            (str "No journal entries recorded yet. "
                 "Click '+ New' to create one."))
       (if (empty? filtered-entries)
         (d/p {:class "entries-empty-notice"}
              "No entries match the selected key filters.")
         (for [entry filtered-entries]
           ($ entry-list-item
              {:key (:id entry)
               :entry entry
               :on-edit on-edit
               :on-delete on-delete})))))))

(defnc entries-by-key-view
  [{:keys [entries
           initial-expanded-key
           on-edit
           on-delete
           on-add-for-key
           now-fn
           tick-ms]}]
  (let [[expanded-keys set-expanded-keys]
        (hooks/use-state (if initial-expanded-key
                           #{initial-expanded-key}
                           #{}))
        get-now (or now-fn core/now-iso-str)
        [now-ts set-now-ts] (hooks/use-state (fn [] (get-now)))
        groups (core/group-entries-by-key entries)]
    (hooks/use-effect
     [expanded-keys now-fn tick-ms]
     (when (seq expanded-keys)
       (set-now-ts (get-now))
       (let [interval-ms (or tick-ms 1000)
             id (js/setInterval (fn [] (set-now-ts (get-now))) interval-ms)]
         (fn [] (js/clearInterval id)))))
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
               :class "btn btn-secondary btn-small key-group-add-btn"
               :aria-label (str "New entry with " key)
               :title (str "New entry with " key)
               :on-click (fn [] (when on-add-for-key (on-add-for-key key)))}
              "+")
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
              (d/span {:class "badge"} (str (count group-entries)))))
            (when expanded?
              (let [latest (first group-entries)
                    since-secs (when latest
                                 (core/elapsed-seconds-between
                                  (:timestamp latest)
                                  now-ts))
                    avg-secs (core/average-interval-seconds group-entries)
                    tw-avg (core/time-weighted-average group-entries key)
                    num-pts (core/numeric-series group-entries key)
                    rate-per-sec (core/rate-of-change-per-second
                                  group-entries
                                  key)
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
                 (when (or avg-secs tw-avg rate-label)
                   (d/div
                    {:class "key-group-since-latest"}
                    (when avg-secs
                      (d/span {:class "entry-elapsed"}
                              (str (core/format-elapsed-duration avg-secs)
                                   " avg between entries")))
                    (when tw-avg
                      (d/span {:class "entry-elapsed"}
                              (str (core/format-number tw-avg)
                                   " time-weighted avg")))
                    (when rate-label
                      (d/span {:class "entry-elapsed"}
                              (str rate-label " avg change")))))
                 (when since-secs
                   ($ entry-gap-divider
                      {:key (str key "-since-latest")
                       :elapsed-label
                       (str (core/format-elapsed-duration since-secs)
                            " since most recent")}))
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
                                   (core/entry-numeric-value prev-entry key))
                        value-delta
                        (when (and (some? cur-val) (some? prev-val))
                          (core/format-signed-delta (- cur-val prev-val)))
                        item ($ entry-list-item
                                {:key (str key "-" (:id entry))
                                 :entry entry
                                 :on-edit on-edit
                                 :on-delete on-delete})]
                    (if (or elapsed value-delta)
                      [item
                       ($ entry-gap-divider
                          {:key (str key "-" (:id entry) "-gap")
                           :elapsed-label elapsed
                           :value-delta-label value-delta})]
                      [item])))
                (map vector
                     group-entries
                     (concat (rest group-entries) [nil])))))))))))
  ))

(defnc app-root []
  (let [[default-tab set-default-tab]
        (hooks/use-state
         (fn [] (core/normalize-default-tab (ls/get-item :default-tab))))
        [active-tab set-active-tab]
        (hooks/use-state (fn [] (current-window-tab default-tab)))
        [entries set-entries]
        (hooks/use-state (filterv core/valid-entry?
                                  (or (ls/get-item :journal-entries) [])))
        [pending-ops set-pending-ops]
        (hooks/use-state
         (vec (filter (fn [op]
                        (and (map? op)
                             (string? (:client-tx-id op))
                             (not (str/blank? (:client-tx-id op)))))
                      (or (ls/get-item :pending-ops)
                          []))))
        [last-tx-id set-last-tx-id]
        (hooks/use-state (or (ls/get-item :last-tx-id) 0))
        [editing-entry set-editing-entry] (hooks/use-state nil)
        [initial-new-key set-initial-new-key] (hooks/use-state nil)
        [expanded-key-on-return set-expanded-key-on-return]
        (hooks/use-state nil)
        [config set-config]
        (hooks/use-state (or (ls/get-item :sync-config)
                             {:user-id ""
                              :username ""
                              :password ""}))
        [sync-status set-sync-status] (hooks/use-state nil)
        [theme set-theme]
        (hooks/use-state (fn [] (core/normalize-theme (ls/get-item :theme))))
        syncing-ref (hooks/use-ref false)
        state-ref (hooks/use-ref nil)]

    (set! (.-current state-ref)
          {:entries entries
           :pending-ops pending-ops
           :last-tx-id last-tx-id
           :config config})

    (let [save-local!
          (fn [new-entries new-ops]
            (let [clean-entries (filterv core/valid-entry? (or new-entries []))]
              (set-entries clean-entries)
              (ls/set-item! :journal-entries clean-entries)
              (when new-ops
                (set-pending-ops new-ops)
                (ls/set-item! :pending-ops new-ops))))

          do-sync!
          (fn [& [status-msg force-since-tx-id]]
            (let [msg (when (string? status-msg) status-msg)]
              (when-not (.-current syncing-ref)
                (set! (.-current syncing-ref) true)
                (let [{:keys [entries pending-ops last-tx-id config]}
                      (.-current state-ref)]
                  (if (or (str/blank? (:user-id config))
                          (not (core/valid-email? (:username config))))
                    (do
                      (set! (.-current syncing-ref) false)
                      (when (and msg (not= msg "Syncing on startup..."))
                        (set-sync-status
                         "Configure email username & Sync ID to enable sync.")))
                    (do
                      (when msg
                        (set-sync-status msg))
                      (go
                      (try
                        (let [in-flight (or pending-ops [])
                              url (str "/journal/api/sync/"
                                       (:user-id config))
                              payload (core/prepare-sync-payload
                                       {:last-tx-id last-tx-id
                                        :pending-ops in-flight
                                        :force-since-tx-id
                                        force-since-tx-id})
                              resp
                              (<! (http/post
                                   url
                                   {:basic-auth {:username (:username config)
                                                 :password (:password config)}
                                    :json-params payload}))]
                          (if (= 200 (:status resp))
                            (let [body (:body resp)
                                  server-last-tx (or (:last-tx-id body)
                                                     last-tx-id)
                                  server-txs (or (:transactions body) [])
                                  cur-pending (or (:pending-ops
                                                   (.-current state-ref))
                                                  pending-ops)
                                  cur-entries (or (:entries
                                                   (.-current state-ref))
                                                  entries)
                                  reconciled (core/reconcile-client-state
                                              {:entries cur-entries
                                               :pending-ops cur-pending
                                               :in-flight-ops in-flight
                                               :received-txs server-txs})
                                  clean (filterv core/valid-entry?
                                                 (:entries reconciled))]
                              (set-entries clean)
                              (set-pending-ops (:pending-ops reconciled))
                              (set-last-tx-id server-last-tx)
                              (ls/set-item! :journal-entries clean)
                              (ls/set-item! :pending-ops
                                            (:pending-ops reconciled))
                              (ls/set-item! :last-tx-id server-last-tx)
                              (set-sync-status
                               (str "Synced successfully at "
                                    (core/now-iso-str))))
                            (set-sync-status (str "Sync failed: status "
                                                  (:status resp)))))
                        (catch :default e
                          (set-sync-status (str "Sync error: "
                                                (.-message e))))
                        (finally
                          (set! (.-current syncing-ref) false))))))))))

          do-register!
          (fn [{:keys [user-id username password]}]
            (cond
              (str/blank? user-id)
              (set-sync-status "Please provide a Sync ID.")

              (not (core/valid-email? username))
              (set-sync-status
               "Username must be a valid email address.")

              (str/blank? password)
              (set-sync-status "Please provide a password.")

              :else
              (do
                (set-sync-status "Registering account with backend...")
                (go
                  (try
                    (let [url "/journal/api/register"
                          resp
                          (<! (http/post
                               url
                               {:json-params {:id user-id
                                              :login username
                                              :password password}}))]
                      (if (= 200 (:status resp))
                        (do
                          (let [new-cfg {:user-id user-id
                                         :username username
                                         :password password}]
                            (set-config new-cfg)
                            (ls/set-item! :sync-config new-cfg)
                            (set-last-tx-id 0)
                            (ls/set-item! :last-tx-id 0)
                            (when (.-current state-ref)
                              (set! (.-current state-ref)
                                    (assoc (.-current state-ref)
                                           :config new-cfg
                                           :last-tx-id 0))))
                          (set-sync-status (str "Registered: " (:body resp)))
                          (js/setTimeout
                           (fn []
                             (do-sync! "Syncing full history..." 0))
                           50))
                        (set-sync-status (str "Registration failed: "
                                              (:body resp)))))
                    (catch :default e
                      (set-sync-status (str "Registration error: "
                                            (.-message e)))))))))

          navigate-to!
          (fn [tab]
            (set-active-tab tab)
            (set-window-hash! tab))

          delete-entry!
          (fn [entry]
            (let [clean-entries (filterv core/valid-entry? (or entries []))
                  id (:id entry)
                  del-op (when (and (string? id) (not (str/blank? id)))
                           (core/create-delete-op id))
                  updated-entries (if del-op
                                    (core/apply-transaction
                                     clean-entries del-op)
                                    clean-entries)
                  updated-ops (if del-op
                                (conj pending-ops del-op)
                                pending-ops)]
              (save-local! updated-entries updated-ops)
              (js/setTimeout do-sync! 50)))]

      ;; 1. Sync on mount / startup
      (hooks/use-effect
       :once
       (do-sync! "Syncing on startup...")
       nil)

      ;; 2. Sync on browser reconnect and visibility changes
      (hooks/use-effect
       :once
       (let [on-online (fn [] (do-sync! "Syncing on reconnect..."))
             on-vis (fn []
                      (when (= (.-visibilityState js/document) "visible")
                        (do-sync! "Syncing on focus...")))]
         (.addEventListener js/window "online" on-online)
         (.addEventListener js/document "visibilitychange" on-vis)
         (fn []
           (.removeEventListener js/window "online" on-online)
           (.removeEventListener js/document "visibilitychange" on-vis))))

      ;; 3. Sync active tab with window hash changes (back/forward / links)
      (hooks/use-effect
       [default-tab]
       (let [on-hash (fn []
                       (let [t (current-window-tab default-tab)]
                         (set-active-tab t)
                         (when (not= t :new)
                           (set-editing-entry nil)
                           (set-initial-new-key nil))))]
         (when (exists? js/window)
           (.addEventListener js/window "hashchange" on-hash)
           (when (str/blank? (.-hash (.-location js/window)))
             (set-window-hash! active-tab)))
         (fn []
           (when (exists? js/window)
             (.removeEventListener js/window "hashchange" on-hash)))))

      ;; 4. Apply theme to document root and listen for OS changes in :auto
      (hooks/use-effect
       [theme]
       (apply-theme! theme)
       (when (and (= theme :auto)
                  (exists? js/window)
                  (fn? (.-matchMedia js/window)))
         (let [mq (.matchMedia js/window "(prefers-color-scheme: dark)")
               on-change (fn [e] (apply-theme! :auto (.-matches e)))]
           (when (fn? (.-addEventListener mq))
             (.addEventListener mq "change" on-change)
             (fn [] (.removeEventListener mq "change" on-change))))))

      (d/div
       {:class "app-container"}
       (d/header
        {:class "app-header"}
        (d/a {:class "app-brand"
              :href "./"
              :on-click (fn [e]
                          (.preventDefault e)
                          (set-editing-entry nil)
                          (set-initial-new-key nil)
                          (set-expanded-key-on-return nil)
                          (navigate-to! default-tab))}
             (d/img {:src "icon-192.png"
                     :alt "Structured Data Journal Icon"
                     :class "app-logo"})
             (d/h1 {:class "app-title"} "Structured Data Journal"))
        (let [theme-label (case theme
                            :light "Theme: Light (switch to dark)"
                            :dark "Theme: Dark (switch to auto)"
                            "Theme: Auto (switch to light)")
              theme-icon (case theme
                           :light sun-symbol
                           :dark moon-symbol
                           auto-theme-symbol)]
          (d/button
           {:type "button"
            :class "btn btn-secondary btn-small theme-toggle-btn"
            :aria-label theme-label
            :title theme-label
            :on-click (fn []
                        (let [next-t (core/next-theme theme)]
                          (set-theme next-t)
                          (ls/set-item! :theme next-t)))}
           theme-icon)))
       (d/nav
        {:class "nav-tabs"}
        (d/a {:class (str "tab-btn"
                          (when (= active-tab :entries) " active"))
              :href "#entries"
              :on-click #(navigate-to! :entries)}
             (str "Entries (" (count entries) ")"))
        (d/a {:class (str "tab-btn"
                          (when (= active-tab :keys) " active"))
              :href "#keys"
              :on-click (fn []
                          (set-expanded-key-on-return nil)
                          (navigate-to! :keys))}
             "Keys")
        (d/a {:class (str "tab-btn"
                          (when (= active-tab :new) " active"))
              :href "#new"
              :on-click (fn []
                          (set-editing-entry nil)
                          (set-initial-new-key nil)
                          (navigate-to! :new))}
             "+ New")
        (d/a {:class (str "tab-btn"
                          (when (= active-tab :dashboard) " active"))
              :href "#dashboard"
              :on-click #(navigate-to! :dashboard)}
             "Dashboard")
        (d/a {:class (str "tab-btn"
                          (when (= active-tab :settings) " active"))
              :href "#settings"
              :on-click #(navigate-to! :settings)}
             "Sync / Settings"))

       (case active-tab
         :entries
         ($ entries-list-view
            {:entries entries
             :on-edit (fn [entry]
                        (set-editing-entry entry)
                        (set-initial-new-key nil)
                        (navigate-to! :new))
             :on-delete delete-entry!})

         :keys
         ($ entries-by-key-view
            {:entries entries
             :initial-expanded-key expanded-key-on-return
             :on-edit (fn [entry]
                        (set-editing-entry entry)
                        (set-initial-new-key nil)
                        (navigate-to! :new))
             :on-add-for-key (fn [k]
                               (set-editing-entry nil)
                               (set-expanded-key-on-return nil)
                               (set-initial-new-key k)
                               (navigate-to! :new))
             :on-delete delete-entry!})

         :new
         (d/div
          {}
          ($ entry-form
             {:initial-entry editing-entry
              :initial-key initial-new-key
              :all-entries entries
              :on-cancel (fn []
                           (let [return-key initial-new-key]
                             (set-initial-new-key nil)
                             (if return-key
                               (do
                                 (set-expanded-key-on-return return-key)
                                 (navigate-to! :keys))
                               (do
                                 (set-expanded-key-on-return nil)
                                 (navigate-to! :entries)))))
              :on-save
              (fn [entry]
                (let [return-key initial-new-key
                      put-op (core/create-put-op entry)
                      updated-entries (core/apply-transaction entries put-op)
                      updated-ops (conj pending-ops put-op)]
                  (save-local! updated-entries updated-ops)
                  (set-editing-entry nil)
                  (set-initial-new-key nil)
                  (if return-key
                    (do
                      (set-expanded-key-on-return return-key)
                      (navigate-to! :keys))
                    (do
                      (set-expanded-key-on-return nil)
                      (navigate-to! :entries)))
                  (js/setTimeout do-sync! 50)))}))

         :dashboard
         (d/div
          {}
          ($ dashboard-view {:entries entries}))

         :settings
         (d/div
          {}
          ($ settings-view
             {:config config
              :pending-ops pending-ops
              :default-tab default-tab
              :on-change-default-tab
              (fn [tab]
                (let [t (core/normalize-default-tab tab)]
                  (set-default-tab t)
                  (ls/set-item! :default-tab t)))
              :sync-status sync-status
              :on-save-config
              (fn [new-cfg]
                (let [cur-entries (or (:entries (.-current state-ref))
                                      entries)
                      cur-pending (or (:pending-ops (.-current state-ref))
                                      pending-ops)
                      queued-ops (core/queue-entries-for-sync
                                  cur-entries cur-pending)]
                  (set-config new-cfg)
                  (ls/set-item! :sync-config new-cfg)
                  (set-pending-ops queued-ops)
                  (ls/set-item! :pending-ops queued-ops)
                  (set-last-tx-id 0)
                  (ls/set-item! :last-tx-id 0)
                  (when (.-current state-ref)
                    (set! (.-current state-ref)
                          (assoc (.-current state-ref)
                                 :config new-cfg
                                 :pending-ops queued-ops
                                 :last-tx-id 0)))
                  (set-sync-status "Settings saved. Syncing full history...")
                  (js/setTimeout
                   (fn []
                     (do-sync! "Syncing full history..." 0))
                   50)))
              :on-register do-register!
              :on-sync do-sync!}))

         nil)))))

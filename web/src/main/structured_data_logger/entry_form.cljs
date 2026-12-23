(ns structured-data-logger.entry-form
  (:require [helix.core :refer [defnc $]]
            [helix.hooks :as hooks]
            [helix.dom :as d]
            [clojure.string :as str]
            [taoensso.telemere :as tel]
            [structured-data-logger.core :as core]
            [structured-data-logger.geolocation :as geo]))

(def close-symbol "\u2715")

(defn parse-val
  "recognize and parse a string as an integer or as a float"
  [v]
  (let [trimmed (str/trim (str v))]
    (cond
      (re-matches #"^-?\d+$" trimmed) (js/parseInt trimmed 10)
      (re-matches #"^-?\d+\.\d+$" trimmed) (js/parseFloat trimmed)
      :else trimmed)))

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

(defn value-input-mode
  "Returns \"decimal\" by default or when key-name's history is mostly
   numeric, and \"text\" when historical values are predominantly text."
  [all-entries key-name]
  (let [k-str (core/to-kebab-case key-name)]
    (if (str/blank? k-str)
      "decimal"
      (let [kw (keyword k-str)
            vals (->> (or all-entries [])
                      (keep (fn [e] (get-in e [:data kw])))
                      (remove (fn [v] (or (nil? v) (str/blank? (str v))))))]
        (if (empty? vals)
          "decimal"
          (let [num-count (count (filter (fn [v]
                                           (some?
                                            (core/parse-numeric-value v)))
                                         vals))
                text-count (- (count vals) num-count)]
            (if (>= num-count text-count) "decimal" "text")))))))

(defn- make-datalist-focus-handler
  "Returns an :on-input handler that focuses val-input-ref when a known key
   is selected from a datalist."
  [all-entries val-input-ref]
  (fn [e]
    (let [v (core/format-key-input (.. e -target -value))
          known? (contains? (set (core/all-known-keys all-entries)) v)]
      (when (and (datalist-selection-event? e)
                 (not (str/blank? v))
                 known?
                 (.-current val-input-ref))
        (let [el (.-current val-input-ref)]
          (set! (.-inputMode el) (value-input-mode all-entries v))
          (.focus el))))))

(defnc gps-button [{:keys [navigator-obj on-coords]}]
  (let [[locating? set-locating?] (hooks/use-state false)
        handle-click
        (fn []
          (set-locating? true)
          (geo/get-browser-geolocation
           navigator-obj
           (fn [coords-str]
             (set-locating? false)
             (when on-coords (on-coords coords-str)))
           (fn [err-msg]
             (set-locating? false)
             (if (exists? js/alert)
               (js/alert (str "GPS error: " err-msg))
               (tel/log! :warn (str "GPS error: " err-msg))))))]
    (d/button {:type "button"
               :class "btn btn-secondary btn-small btn-gps"
               :title "Use current GPS location"
               :disabled locating?
               :on-click handle-click}
              (if locating? "..." geo/gps-symbol))))

(defnc entry-kv-row
  [{:keys [idx item all-entries navigator-obj on-change on-remove]}]
  (let [row-vals (if (str/blank? (:key item))
                   []
                   (core/all-known-values all-entries (:key item)))
        dl-id (str "row-vals-dl-" idx)
        val-input-ref (hooks/use-ref nil)]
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
               :on-input (make-datalist-focus-handler
                          all-entries val-input-ref)})
     (d/input {:ref val-input-ref
               :value (:val item)
               :placeholder "Value"
               :input-mode (value-input-mode all-entries (:key item))
               :list dl-id
               :on-change
               (fn [e]
                 (let [v (.. e -target -value)]
                   (on-change idx :val v)))})
     (d/datalist
      {:id dl-id}
      (for [v row-vals]
        (d/option {:key (str "rv-" idx "-" v) :value v})))
     ($ gps-button
        {:navigator-obj navigator-obj
         :on-coords (fn [coords-str]
                      (when (str/blank? (:key item))
                        (on-change idx :key "location"))
                      (on-change idx :val coords-str))})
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
             (focus-val-input)))]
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
                :on-input (make-datalist-focus-handler
                           all-entries val-input-ref)})
      (d/input {:ref val-input-ref
                :placeholder "Value (numeric, text)"
                :value new-key-val
                :input-mode (value-input-mode all-entries new-key-name)
                :list "new-key-values-datalist"
                :on-change (fn [e]
                             (set-new-key-val (.. e -target -value)))})
      ($ gps-button
         {:navigator-obj navigator-obj
          :on-coords (fn [coords-str]
                       (when (str/blank? new-key-name)
                         (set-new-key-name "location"))
                       (set-new-key-val coords-str))})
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
                                    (when-let [el (.-current val-input-ref)]
                                      (set! (.-inputMode el)
                                            (value-input-mode all-entries k-str)))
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
  [{:keys [on-save initial-entry initial-key all-entries]}]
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

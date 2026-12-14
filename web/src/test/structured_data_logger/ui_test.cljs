(ns structured-data-logger.ui-test
  (:require [cljs.test :refer [deftest is testing async]]
            [helix.core :refer [$]]
            ["jsdom" :refer [JSDOM]]
            [structured-data-logger.core :as core]
            [structured-data-logger.localstorage :as ls]
            [structured-data-logger.ui :as ui]))

(defonce ^:private _init-jsdom
  (let [dom (JSDOM. "<!DOCTYPE html><html><body></body></html>"
                    #js {:url "http://localhost/"})]
    (js/goog.object.set js/goog.global "window" (.-window dom))
    (js/goog.object.set js/goog.global "document" (.. dom -window -document))
    (js/Object.defineProperty
     js/goog.global "navigator"
     #js {:value (.. dom -window -navigator)
          :configurable true
          :writable true})))

(deftest parse-val-test
  (testing "parse-val correctly handles integer, float, and string values"
    (is (= 42 (ui/parse-val "42")))
    (is (= -7 (ui/parse-val "-7")))
    (is (= 0 (ui/parse-val "0")))
    (is (= 3.14 (ui/parse-val "3.14")))
    (is (= -0.5 (ui/parse-val "-0.5")))
    (is (= "normal" (ui/parse-val "normal")))
    (is (= "120/80" (ui/parse-val "120/80")))
    (is (= "hello world" (ui/parse-val "  hello world  ")))))

(deftest format-kv-test
  (testing "format-kv displays key and value with colon when value is present"
    (is (= "food: oatmeal" (ui/format-kv :food "oatmeal")))
    (is (= "count: 42" (ui/format-kv :count 42)))
    (is (= "temp: 98.6" (ui/format-kv :temp 98.6)))
    (is (= "active: false" (ui/format-kv :active false))))
  (testing "format-kv displays only key without colon when value is empty"
    (is (= "fasting" (ui/format-kv :fasting nil)))
    (is (= "fasting" (ui/format-kv :fasting "")))
    (is (= "fasting" (ui/format-kv :fasting "   ")))
    (is (= "tag" (ui/format-kv "tag" "")))))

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
    (doseq [[script-name script] ui/starter-scripts]
      (testing (str "starter script: " script-name)
        (let [res (core/eval-sci script {:entries sample-entries})]
          (is (nil? (:error res))
              (str script-name " failed with error: " (:error res)))
          (is (some? (:result res))
              (str script-name " returned nil result"))
          (when (= script-name "Recent Window (Last 7 Days)")
            (is (= 2 (count (:result res)))
                "Recent Window should match current entries")))))))

(deftest window-tab-hash-test
  (testing "current-window-tab defaults to :entries when window has no hash"
    (is (= :entries (ui/current-window-tab))))
  (testing "window hash synchronization with mock window"
    (let [fake-location #js {:hash "#dashboard"}
          fake-window #js {:location fake-location}]
      (js/goog.object.set js/goog.global "window" fake-window)
      (try
        (is (= :dashboard (ui/current-window-tab)))
        (ui/set-window-hash! :settings)
        (is (= "#settings" (.-hash fake-location)))
        (ui/set-window-hash! :entries)
        (is (= "#entries" (.-hash fake-location)))
        (finally
          ;; Restore window to JSDOM window instead of deleting
          (let [dom (js/require "jsdom")
                jsdom (.-JSDOM dom)
                d (jsdom. "<!DOCTYPE html><html><body></body></html>"
                          #js {:url "http://localhost/"})]
            (js/goog.object.set js/goog.global "window" (.-window d))))))))

(deftest entry-list-item-rtl-test
  (testing "EntryListItem renders text content and triggers on-edit / on-delete"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          sample {:id "e1"
                  :timestamp "2026-09-10T12:00:00Z"
                  :description "Morning run"
                  :data {:miles 3.5 :fasting nil}}
          edited (atom nil)
          deleted (atom nil)
          view (render ($ ui/entry-list-item
                          {:entry sample
                           :on-edit #(reset! edited %)
                           :on-delete #(reset! deleted %)}))]
      (try
        (let [container (.-container view)
              item (.querySelector container ".entry-list-item")
              content (.querySelector item ".entry-content")
              actions (.querySelector item ".entry-actions")
              edit-btn (.getByText screen "Edit")
              delete-btn (.getByText screen "Delete")]
          (is (some? content))
          (is (some? actions))
          (is (.contains actions edit-btn))
          (is (.contains actions delete-btn)))
        (is (some? (.getByText screen "Morning run")))
        (is (some? (.getByText screen "miles: 3.5")))
        (is (some? (.getByText screen "fasting")))
        (.click fire-event (.getByText screen "Edit"))
        (is (= sample @edited))
        ;; First click swaps button text to "Really?" without deleting
        (.click fire-event (.getByText screen "Delete"))
        (is (nil? @deleted))
        (is (some? (.getByText screen "Really?")))
        ;; Clicking elsewhere resets "Really?" back to "Delete"
        (.click fire-event (.getByText screen "Morning run"))
        (is (nil? @deleted))
        (is (nil? (.queryByText screen "Really?")))
        (is (some? (.getByText screen "Delete")))
        ;; Second click on "Really?" confirms deletion
        (.click fire-event (.getByText screen "Delete"))
        (.click fire-event (.getByText screen "Really?"))
        (is (= sample @deleted))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "EntryListItem renders stats on a separate line below date"
  (testing "entry-gap-divider renders elapsed and delta with separator"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ ui/entry-gap-divider
                          {:elapsed-label "2d"
                           :value-delta-label "+5"}))]
      (try
        (let [container (.-container view)
              divider (.querySelector container ".entry-gap-divider")
              pill (.querySelector container ".entry-gap-pill")]
          (is (some? divider))
          (is (some? pill))
          (is (some? (.getByText screen "2d")))
          (is (some? (.getByText screen "\u00B7")))
          (is (some? (.getByText screen "+5"))))
        (finally
          ((js/goog.object.get view "unmount")))))
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ ui/entry-gap-divider
                          {:elapsed-label "3h"}))]
      (try
        (let [container (.-container view)]
          (is (some? (.getByText screen "3h")))
          (is (nil? (.querySelector container ".entry-gap-sep"))))
        (finally
          ((js/goog.object.get view "unmount"))))))))

(deftest entries-list-view-rtl-test
  (testing "EntriesListView renders empty state without header or Add button"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ ui/entries-list-view {:entries []}))]
      (try
        (is (nil? (.queryByText screen "Entries (0)")))
        (is (some? (.getByText
                    screen
                    (str "No journal entries recorded yet. "
                         "Click '+ New' to create one."))))
        (is (nil? (.queryByText screen "+ Add Entry")))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "EntriesListView renders list of entries without header"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          entries [{:id "1"
                    :timestamp "2026-09-01T10:00:00Z"
                    :description "Older Entry"}
                   {:id "2"
                    :timestamp "2026-09-15T10:00:00Z"
                    :description "Newer Entry"}]
          view (render ($ ui/entries-list-view {:entries entries}))]
      (try
        (is (nil? (.queryByText screen "Entries (2)")))
        (is (some? (.getByText screen "Older Entry")))
        (is (some? (.getByText screen "Newer Entry")))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "EntriesListView filters entries by selected key chips"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          entries [{:id "1"
                    :timestamp "2026-09-01T10:00:00Z"
                    :description "Entry with pills"
                    :data {:pills "aspirin"}}
                   {:id "2"
                    :timestamp "2026-09-02T10:00:00Z"
                    :description "Entry with food"
                    :data {:food "apple"}}
                   {:id "3"
                    :timestamp "2026-09-03T10:00:00Z"
                    :description "Entry with mileage"
                    :data {:mileage 50}}]
          view (render ($ ui/entries-list-view {:entries entries}))]
      (try
        (let [toggle-btn (.getByRole screen "button"
                                     #js {:name #"Filter by key"})]
          (is (= "false" (.getAttribute toggle-btn "aria-expanded")))
          (is (nil? (.queryByText screen "All")))
          (is (nil? (.queryByText screen "pills")))
          (.click fire-event toggle-btn)
          (is (= "true" (.getAttribute toggle-btn "aria-expanded")))
          (let [all-chip (.getByText screen "All")
                pills-chip (.getByText screen "pills")
                food-chip (.getByText screen "food")]
            (is (.contains (.-classList all-chip) "active"))
            (is (some? (.getByText screen "Entry with pills")))
            (is (some? (.getByText screen "Entry with food")))
            (is (some? (.getByText screen "Entry with mileage")))
            ;; Filter by pills
            (.click fire-event pills-chip)
            (is (not (.contains (.-classList all-chip) "active")))
            (is (.contains (.-classList pills-chip) "active"))
            (is (some? (.getByText screen "Entry with pills")))
            (is (nil? (.queryByText screen "Entry with food")))
            (is (nil? (.queryByText screen "Entry with mileage")))
            ;; Multi-select: toggle food as well (OR)
            (.click fire-event food-chip)
            (is (.contains (.-classList food-chip) "active"))
            (is (some? (.getByText screen "Entry with pills")))
            (is (some? (.getByText screen "Entry with food")))
            (is (nil? (.queryByText screen "Entry with mileage")))
            ;; Reset by clicking "All"
            (.click fire-event all-chip)
            (is (.contains (.-classList all-chip) "active"))
            (is (not (.contains (.-classList pills-chip) "active")))
            (is (some? (.getByText screen "Entry with mileage")))
            ;; Collapse while a filter is active
            (.click fire-event pills-chip)
            (.click fire-event toggle-btn)
            (is (= "false" (.getAttribute toggle-btn "aria-expanded")))
            (is (nil? (.queryByText screen "pills")))
            (is (some? (.getByText screen "1")))
            (is (some? (.getByText screen "Entry with pills")))
            (is (nil? (.queryByText screen "Entry with food")))))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "EntriesListView orders filter key chips using blended-keys"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          entries [{:id "1" :timestamp "2026-09-01T10:00:00Z"
                    :data {:calories 200}}
                   {:id "2" :timestamp "2026-09-02T10:00:00Z"
                    :data {:calories 300}}
                   {:id "3" :timestamp "2026-09-03T10:00:00Z"
                    :data {:food "oatmeal" :pills "aspirin"}}]
          view (render ($ ui/entries-list-view {:entries entries}))]
      (try
        (let [toggle-btn (.getByRole screen "button"
                                     #js {:name #"Filter by key"})]
          (.click fire-event toggle-btn)
          (let [container (.-container view)
                chips (array-seq
                       (.querySelectorAll
                        container
                        ".entry-filter-bar .chip"))
                chip-texts (mapv (fn [c] (.-textContent c)) chips)]
            (is (= ["All" "food" "calories" "pills"] chip-texts))))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "AppRoot displays entries count in the Entries nav tab button"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ ui/app-root))]
      (try
        (is (some? (.getByText screen "Entries (0)")))
        (finally
          ((js/goog.object.get view "unmount")))))))

(deftest entry-form-subcomponents-test
  (testing "EntryKvRow and EntryAddField are exposed as decomposed components"
    (is (fn? ui/entry-kv-row))
    (is (fn? ui/entry-add-field)))

  (testing "EntryKvRow renders inputs and triggers callbacks"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          changed (atom nil)
          removed (atom nil)
          view (render ($ ui/entry-kv-row
                          {:idx 0
                           :item {:key "pills" :val "aspirin"}
                           :all-entries []
                           :on-change (fn [idx field val]
                                        (reset! changed [idx field val]))
                           :on-remove (fn [idx] (reset! removed idx))}))]
      (try
        (let [key-input (.getByPlaceholderText screen "key-name")
              val-input (.getByPlaceholderText screen "Value")]
          (is (= "pills" (.-value key-input)))
          (is (= "aspirin" (.-value val-input)))
          (.change fire-event val-input #js {:target #js {:value "ibuprofen"}})
          (is (= [0 :val "ibuprofen"] @changed))
          (.click fire-event (.getByText screen ui/close-symbol))
          (is (= 0 @removed)))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "EntryAddField renders and triggers on-add"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          added (atom false)
          view (render ($ ui/entry-add-field
                          {:all-entries []
                           :new-key-name "mileage"
                           :set-new-key-name (fn [_])
                           :new-key-val "25"
                           :set-new-key-val (fn [_])
                           :on-add #(reset! added true)}))]
      (try
        (is (some? (.getByText screen "+ Add")))
        (.click fire-event (.getByText screen "+ Add"))
        (is (true? @added))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "EntryAddField focuses value field when a suggested key is clicked"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          key-val (atom "")
          view (render ($ ui/entry-add-field
                          {:all-entries [{:id "1"
                                          :timestamp "2026-09-01T10:00:00Z"
                                          :description "test"
                                          :data {:pills "aspirin"}}]
                           :new-key-name @key-val
                           :set-new-key-name #(reset! key-val %)
                           :new-key-val ""
                           :set-new-key-val (fn [_])
                           :on-add (fn [])}))]
      (try
        (let [chip (.getByText screen "pills")
              val-input (.getByPlaceholderText screen "Value (numeric, text)")]
          (is (not= (.-activeElement js/document) val-input))
          (.click fire-event chip)
          (is (= "pills" @key-val))
          (is (= (.-activeElement js/document) val-input)))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "EntryAddField does NOT focus value field on typing a matching key"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          key-val (atom "")
          view (render ($ ui/entry-add-field
                          {:all-entries [{:id "1"
                                          :timestamp "2026-09-01T10:00:00Z"
                                          :description "test"
                                          :data {:test 1 :test-xyz 2}}]
                           :new-key-name @key-val
                           :set-new-key-name #(reset! key-val %)
                           :new-key-val ""
                           :set-new-key-val (fn [_])
                           :on-add (fn [])}))]
      (try
        (let [key-input (.getByPlaceholderText
                         screen "Key name (e.g. pills, mileage)")
              val-input (.getByPlaceholderText screen "Value (numeric, text)")]
          (.focus key-input)
          (is (= (.-activeElement js/document) key-input))
          ;; Typing 'test' with insertText InputEvent
          (.input fire-event key-input
                  #js {:target #js {:value "test"}
                       :inputType "insertText"})
          (is (not= (.-activeElement js/document) val-input))
          (is (= (.-activeElement js/document) key-input)))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "EntryAddField focuses value field when selecting from datalist"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          key-val (atom "")
          view (render ($ ui/entry-add-field
                          {:all-entries [{:id "1"
                                          :timestamp "2026-09-01T10:00:00Z"
                                          :description "test"
                                          :data {:test 1 :test-xyz 2}}]
                           :new-key-name @key-val
                           :set-new-key-name #(reset! key-val %)
                           :new-key-val ""
                           :set-new-key-val (fn [_])
                           :on-add (fn [])}))]
      (try
        (let [key-input (.getByPlaceholderText
                         screen "Key name (e.g. pills, mileage)")
              val-input (.getByPlaceholderText screen "Value (numeric, text)")]
          (.focus key-input)
          ;; Selecting from datalist dropdown: inputType is undefined (Chrome)
          ;; or insertReplacementText (Firefox)
          (.input fire-event key-input
                  #js {:target #js {:value "test"}
                       :inputType "insertReplacementText"})
          (is (= (.-activeElement js/document) val-input)))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "EntryAddField provides GPS button that populates coordinates"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          new-k (atom "")
          new-v (atom "")
          mock-nav #js {:geolocation
                        #js {:getCurrentPosition
                             (fn [cb _]
                               (cb #js {:coords
                                        #js {:latitude 37.7749
                                             :longitude -122.4194}}))}}
          view (render ($ ui/entry-add-field
                          {:all-entries []
                           :new-key-name @new-k
                           :set-new-key-name #(reset! new-k %)
                           :new-key-val @new-v
                           :set-new-key-val #(reset! new-v %)
                           :navigator-obj mock-nav
                           :on-add (fn [])}))]
      (try
        (let [gps-btn (.getByTitle screen "Use current GPS location")]
          (is (some? gps-btn))
          (.click fire-event gps-btn)
          (is (= "location" @new-k))
          (is (= "37.774900, -122.419400" @new-v)))
        (finally
          ((js/goog.object.get view "unmount"))))))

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
      (ui/get-browser-geolocation mock-nav #(reset! result %) (fn [_]))
      (is (= [true false] @calls))
      (is (= "37.774900, -122.419400" @result)))))

  (testing "entry-form has Save button in header row and no Cancel button"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ ui/entry-form
                          {:initial-entry nil
                           :all-entries []
                           :on-save (fn [_])
                           :on-cancel (fn [])}))]
      (try
        (let [container (.-container view)
              header-row (.querySelector container ".card-header-row")
              save-btn (when header-row
                         (.querySelector header-row "button"))
              cancel-btn (.queryByText screen "Cancel")]
          (is (some? header-row))
          (is (some? save-btn))
          (is (= "Save Entry" (when save-btn (.-textContent save-btn))))
          (is (nil? cancel-btn)))
        (finally
          ((js/goog.object.get view "unmount"))))))


(deftest format-kv-component-test
  (testing "format-kv-component renders a link for location keys"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ ui/format-kv-component
                          {:k :location :v "37.774900, -122.419400"}))]
      (try
        (let [link (.getByRole screen "link")]
          (is (some? link))
          (is (= (str "https://www.google.com/maps/search/?api=1&"
                      "query=37.774900,-122.419400")
                 (.-href link))))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "format-kv-component renders regular text for non-location keys"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ ui/format-kv-component
                          {:k :food :v "oatmeal"}))]
      (try
        (is (some? (.getByText screen "food: oatmeal")))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "chip-scale-class scales from chip-scale-1 down to chip-scale-5"
    (is (= "chip-scale-1" (ui/chip-scale-class 0 5)))
    (is (= "chip-scale-2" (ui/chip-scale-class 1 5)))
    (is (= "chip-scale-3" (ui/chip-scale-class 2 5)))
    (is (= "chip-scale-4" (ui/chip-scale-class 3 5)))
    (is (= "chip-scale-5" (ui/chip-scale-class 4 5))))

  (testing "suggested key chips span from larger to smaller scale classes"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          entries [{:id "1" :timestamp "2026-09-01T10:00:00Z"
                    :description "test 1" :data {:alpha 1 :beta 2 :gamma 3}}
                   {:id "2" :timestamp "2026-09-02T10:00:00Z"
                    :description "test 2" :data {:alpha 1 :beta 2}}]
          view (render ($ ui/entry-add-field
                          {:all-entries entries
                           :new-key-name ""
                           :set-new-key-name (fn [_])
                           :new-key-val ""
                           :set-new-key-val (fn [_])
                           :on-add (fn [])}))]
      (try
        (let [chip-first (.getByText screen "alpha")
              chip-last (.getByText screen "gamma")]
          (is (.contains (.-classList chip-first) "chip-scale-1"))
          (is (.contains (.-classList chip-last) "chip-scale-5")))
        (finally
          ((js/goog.object.get view "unmount")))))))

(deftest entries-by-key-view-rtl-test
  (testing "shows empty notice when no keyed entries exist"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ ui/entries-by-key-view
                          {:entries [{:id "1"
                                      :timestamp "2026-09-01T10:00:00Z"
                                      :description "No data"
                                      :data {}}]
                           :on-edit (fn [_])
                           :on-delete (fn [_])}))]
      (try
        (is (some? (.getByText screen
                               "No keyed journal entries recorded yet.")))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "groups entries by key, expands/collapses, ordered date desc"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          entries [{:id "1"
                    :timestamp "2026-09-01T10:00:00Z"
                    :description "Older food entry"
                    :data {:food "oatmeal" :mood "good"}}
                   {:id "2"
                    :timestamp "2026-09-03T10:00:00Z"
                    :description "Newer food entry"
                    :data {:food "salad"}}]
          view (render ($ ui/entries-by-key-view
                          {:entries entries
                           :on-edit (fn [_])
                           :on-delete (fn [_])}))]
      (try
        (is (some? (.getByText screen "food")))
        (is (some? (.getByText screen "mood")))
        (is (some? (.getByText screen "2")))
        (is (nil? (.queryByText screen "Newer food entry")))
        (is (nil? (.queryByText screen "Older food entry")))

        (let [food-btn (.closest (.getByText screen "food") "button")]
          (.click fire-event food-btn)
          (let [newer (.getByText screen "Newer food entry")
                older (.getByText screen "Older food entry")
                dividers (array-seq
                          (.querySelectorAll (.-container view)
                                             ".entry-gap-divider"))]
            (is (some? newer))
            (is (some? older))
            (is (= 2 (count dividers)))
            (is (= 4 (.compareDocumentPosition (first dividers) newer)))
            (is (= 4 (.compareDocumentPosition newer (second dividers))))
            (is (= 4 (.compareDocumentPosition (second dividers) older)))
            (is (= 1 (count (.getAllByText screen "2d")))))

          (.click fire-event food-btn)
          (is (nil? (.queryByText screen "Newer food entry")))
          (is (nil? (.queryByText screen "Older food entry"))))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "orders key headers using blended-keys"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          entries [{:id "1" :timestamp "2026-09-01T10:00:00Z"
                    :data {:calories 200}}
                   {:id "2" :timestamp "2026-09-02T10:00:00Z"
                    :data {:calories 300}}
                   {:id "3" :timestamp "2026-09-03T10:00:00Z"
                    :data {:food "oatmeal" :pills "aspirin"}}]
          view (render ($ ui/entries-by-key-view
                          {:entries entries
                           :on-edit (fn [_])
                           :on-delete (fn [_])}))]
      (try
        (let [container (.-container view)
              names (array-seq
                     (.querySelectorAll container ".key-group-name"))
              name-texts (mapv (fn [el] (.-textContent el)) names)]
          (is (= ["food" "calories" "pills"] name-texts)))
        (finally
          ((js/goog.object.get view "unmount")))))))

(deftest entries-by-key-since-most-recent-test
  (testing "displays time since most recent at top and updates with clock"
    (async done
      (let [rtl (js/require "@testing-library/react")
            render (.-render rtl)
            screen (.-screen rtl)
            fire-event (.-fireEvent rtl)
            now-atom (atom "2026-09-03T10:00:05Z")
            entries [{:id "1"
                      :timestamp "2026-09-01T10:00:00Z"
                      :description "Older food entry"
                      :data {:food "oatmeal"}}
                     {:id "2"
                      :timestamp "2026-09-03T10:00:00Z"
                      :description "Newer food entry"
                      :data {:food "salad"}}]
            view (render ($ ui/entries-by-key-view
                            {:entries entries
                             :now-fn (fn [] @now-atom)
                             :tick-ms 25
                             :on-edit (fn [_])
                             :on-delete (fn [_])}))]
        (let [food-btn (.closest (.getByText screen "food") "button")]
          (.click fire-event food-btn)
          (let [since-el (.getByText screen "5s since most recent")
                newer (.getByText screen "Newer food entry")]
            (is (some? since-el))
            (is (some? (.closest since-el ".entry-gap-divider")))
            (is (nil? (.closest since-el ".key-group-since-latest")))
            (is (= 4 (.compareDocumentPosition since-el newer))))
          (reset! now-atom "2026-09-03T10:00:15Z")
          (js/setTimeout
           (fn []
             (try
               (is (some? (.getByText screen "15s since most recent")))
               (finally
                 ((js/goog.object.get view "unmount"))
                 (done))))
           60))))))

(deftest entries-by-key-add-button-test
  (testing "renders + button to the left of each key and triggers callback"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          added-key (atom nil)
          entries [{:id "1"
                    :timestamp "2026-09-01T10:00:00Z"
                    :description "Meal"
                    :data {:food "oatmeal"}}]
          view (render ($ ui/entries-by-key-view
                          {:entries entries
                           :on-add-for-key (fn [k] (reset! added-key k))}))]
      (try
        (let [add-btn (.getByRole screen "button"
                                  #js {:name "New entry with food"})
              key-el (.getByText screen "food")]
          (is (= "+" (.-textContent add-btn)))
          (is (= 4 (.compareDocumentPosition add-btn key-el)))
          (.click fire-event add-btn)
          (is (= "food" @added-key))
          (is (nil? (.queryByText screen "Meal"))))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "entry-form prepopulates new-key-name and focuses value when initial-key is given"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ ui/entry-form
                          {:initial-key "food"
                           :all-entries []
                           :on-save (fn [_])
                           :on-cancel (fn [])}))]
      (try
        (let [key-input (.getByPlaceholderText
                         screen "Key name (e.g. pills, mileage)")
              val-input (.getByPlaceholderText
                         screen "Value (numeric, text)")]
          (is (= "food" (.-value key-input)))
          (is (= val-input (.-activeElement js/document))))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "entry-form does not focus value when initial-key is nil"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ ui/entry-form
                          {:all-entries []
                           :on-save (fn [_])
                           :on-cancel (fn [])}))]
      (try
        (let [val-input (.getByPlaceholderText
                         screen "Value (numeric, text)")]
          (is (not= val-input (.-activeElement js/document))))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "clicking + on Keys view jumps to New view with key prepopulated"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          view (render ($ ui/app-root))]
      (try
        (.click fire-event (.getByText screen "+ New"))
        (let [key-input (.getByPlaceholderText
                         screen "Key name (e.g. pills, mileage)")]
          (.change fire-event key-input #js {:target #js {:value "food"}}))
        (.click fire-event (.getByText screen "Save Entry"))
        (.click fire-event (.getByText screen "Keys"))
        (.click fire-event (.getByRole screen "button"
                                       #js {:name "New entry with food"}))
        (is (some? (.getByText screen "New Journal Entry")))
        (let [key-input (.getByPlaceholderText
                         screen "Key name (e.g. pills, mileage)")]
          (is (= "food" (.-value key-input))))
        (finally
          ((js/goog.object.get view "unmount"))
          (when (exists? js/window)
            (set! (.-hash (.-location js/window)) ""))))))

  (testing "entries-by-key-view expands initial-expanded-key on mount"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          entries [{:id "1"
                    :timestamp "2026-09-01T10:00:00Z"
                    :description "Oatmeal entry"
                    :data {:food "oatmeal"}}]
          view (render ($ ui/entries-by-key-view
                          {:entries entries
                           :initial-expanded-key "food"
                           :on-edit (fn [_])
                           :on-delete (fn [_])}))]
      (try
        (let [food-btn (.closest (.getByText screen "food") "button")]
          (is (= "true" (.getAttribute food-btn "aria-expanded")))
          (is (some? (.getByText screen "Oatmeal entry"))))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "saving from + on Keys view returns to Keys with key expanded"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          view (render ($ ui/app-root))]
      (try
        (.click fire-event (.getByText screen "+ New"))
        (let [key-input (.getByPlaceholderText
                         screen "Key name (e.g. pills, mileage)")
              val-input (.getByPlaceholderText
                         screen "Value (numeric, text)")]
          (.change fire-event key-input #js {:target #js {:value "food"}})
          (.change fire-event val-input #js {:target #js {:value "oatmeal"}}))
        (.click fire-event (.getByText screen "Save Entry"))
        (.click fire-event (.getByText screen "Keys"))
        (.click fire-event (.getByRole screen "button"
                                       #js {:name "New entry with food"}))
        (let [val-input (.getByPlaceholderText
                         screen "Value (numeric, text)")]
          (.change fire-event val-input #js {:target #js {:value "salad"}}))
        (.click fire-event (.getByText screen "Save Entry"))
        (let [keys-tab (.getByText screen "Keys")
              food-btn (.closest (.getByText screen "food") "button")]
          (is (.contains (.-classList keys-tab) "active"))
          (is (= "true" (.getAttribute food-btn "aria-expanded")))
          (is (some? (.getByText screen "food: salad")))
          (is (some? (.getByText screen "food: oatmeal"))))
        (finally
          ((js/goog.object.get view "unmount"))
          (when (exists? js/window)
            (set! (.-hash (.-location js/window)) ""))
          (when (exists? js/localStorage)
            (.clear js/localStorage)))))))

(deftest entries-by-key-avg-interval-test
  (testing "shows avg between entries when 2+ entries exist, hides for 1"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          entries [{:id "1"
                    :timestamp "2026-09-01T10:00:00Z"
                    :description "First food"
                    :data {:food "oatmeal" :mood "good"}}
                   {:id "2"
                    :timestamp "2026-09-02T10:00:00Z"
                    :description "Second food"
                    :data {:food "salad"}}
                   {:id "3"
                    :timestamp "2026-09-05T10:00:00Z"
                    :description "Third food"
                    :data {:food "soup"}}]
          view (render ($ ui/entries-by-key-view
                          {:entries entries
                           :now-fn (fn [] "2026-09-05T10:00:05Z")}))]
      (try
        (.click fire-event (.closest (.getByText screen "food") "button"))
        (is (some? (.getByText screen "5s since most recent")))
        (is (some? (.getByText screen "2d avg between entries")))
        (.click fire-event (.closest (.getByText screen "mood") "button"))
        (is (some? (.getByText screen "4d since most recent")))
        (is (= 1 (count (.getAllByText screen #"avg between entries"))))
        (finally
          ((js/goog.object.get view "unmount")))))))

(deftest theme-toggle-test
  (testing "apply-theme! sets data-theme on documentElement"
    (ui/apply-theme! :auto true)
    (is (= "dark" (.getAttribute (.-documentElement js/document) "data-theme")))
    (ui/apply-theme! :auto false)
    (is (= "light" (.getAttribute (.-documentElement js/document) "data-theme")))
    (ui/apply-theme! :dark false)
    (is (= "dark" (.getAttribute (.-documentElement js/document) "data-theme")))
    (ui/apply-theme! :light true)
    (is (= "light" (.getAttribute (.-documentElement js/document) "data-theme"))))

  (testing "app-root cycles theme Auto -> Light -> Dark -> Auto"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          view (render ($ ui/app-root))]
      (try
        (is (= "light"
               (.getAttribute (.-documentElement js/document) "data-theme")))
        (let [auto-btn (.getByRole
                        screen "button"
                        #js {:name "Theme: Auto (switch to light)"})]
          (is (= ui/auto-theme-symbol (.-textContent auto-btn)))
          (is (= "Theme: Auto (switch to light)"
                 (.getAttribute auto-btn "title")))
          (.click fire-event auto-btn))
        (let [light-btn (.getByRole
                         screen "button"
                         #js {:name "Theme: Light (switch to dark)"})]
          (is (= ui/sun-symbol (.-textContent light-btn)))
          (is (= "light"
                 (.getAttribute (.-documentElement js/document)
                                "data-theme")))
          (.click fire-event light-btn))
        (let [dark-btn (.getByRole
                        screen "button"
                        #js {:name "Theme: Dark (switch to auto)"})]
          (is (= ui/moon-symbol (.-textContent dark-btn)))
          (is (= "dark"
                 (.getAttribute (.-documentElement js/document)
                                "data-theme")))
          (.click fire-event dark-btn))
        (let [back-btn (.getByRole
                        screen "button"
                        #js {:name "Theme: Auto (switch to light)"})]
          (is (= ui/auto-theme-symbol (.-textContent back-btn))))
        (finally
          ((js/goog.object.get view "unmount"))
          (.removeAttribute (.-documentElement js/document) "data-theme")
          (when (exists? js/localStorage)
            (.clear js/localStorage)))))))

(deftest app-header-link-test
  (testing "page/title header links to the app root"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ ui/app-root))]
      (try
        (let [title-el (.getByText screen "Structured Data Journal")
              link (.closest title-el "a")]
          (is (some? link))
          (is (= "./" (.getAttribute link "href"))))
        (finally
          ((js/goog.object.get view "unmount"))))))

(deftest hash-route-no-anchor-scroll-test
  (testing "tab panels do not use DOM ids matching hash routes"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          view (render ($ ui/app-root))]
      (try
        (is (nil? (.querySelector (.-container view) "#entries")))
        (finally
          ((js/goog.object.get view "unmount")))))))

(deftest default-tab-setting-test
  (testing "settings-view renders Default Tab select and calls on-change"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          changed (atom nil)
          view (render ($ ui/settings-view
                          {:config {:user-id "" :username "" :password ""}
                           :pending-ops []
                           :default-tab :entries
                           :on-change-default-tab (fn [t] (reset! changed t))
                           :on-save-config (fn [_])
                           :on-register (fn [_])
                           :on-sync (fn [_])}))]
      (try
        (is (some? (.getByText screen "Login & Sync")))
        (is (some? (.getByText screen "App Settings")))
        (let [sel (.getByLabelText screen "Default Tab")]
          (is (= "entries" (.-value sel)))
          (.change fire-event sel #js {:target #js {:value "keys"}})
          (is (= :keys @changed)))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "app-root launches on saved :default-tab when hash is empty"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)]
      (when (exists? js/localStorage)
        (.setItem js/localStorage ":default-tab" ":keys"))
      (when (exists? js/window)
        (set! (.-hash (.-location js/window)) ""))
      (let [view (render ($ ui/app-root))]
        (try
          (let [keys-tab (.getByText screen "Keys")]
            (is (.contains (.-classList keys-tab) "active")))
          (finally
            ((js/goog.object.get view "unmount"))
            (when (exists? js/window)
              (set! (.-hash (.-location js/window)) ""))
            (when (exists? js/localStorage)
              (.clear js/localStorage)))))))

  (testing "clicking header link navigates to configured default-tab"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)]
      (when (exists? js/localStorage)
        (.setItem js/localStorage ":default-tab" ":keys"))
      (when (exists? js/window)
        (set! (.-hash (.-location js/window)) "#settings"))
      (let [view (render ($ ui/app-root))]
        (try
          (let [settings-tab (.getByText screen "Sync / Settings")]
            (is (.contains (.-classList settings-tab) "active")))
          (.click fire-event
                  (.closest (.getByText screen "Structured Data Journal") "a"))
          (let [keys-tab (.getByText screen "Keys")]
            (is (.contains (.-classList keys-tab) "active")))
          (finally
            ((js/goog.object.get view "unmount"))
            (when (exists? js/window)
              (set! (.-hash (.-location js/window)) ""))
            (when (exists? js/localStorage)
              (.clear js/localStorage)))))))))

(deftest keys-view-numeric-stats-test
  (testing "renders time-weighted avg, rate of change, and per-row deltas"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          entries [{:id "w1"
                    :timestamp "2026-09-01T00:00:00Z"
                    :description "Morning"
                    :data {:weight 180}}
                   {:id "w2"
                    :timestamp "2026-09-02T00:00:00Z"
                    :description "Next day"
                    :data {:weight 178}}]
          view (render ($ ui/entries-by-key-view
                          {:entries entries
                           :initial-expanded-key "weight"
                           :now-fn (fn [] "2026-09-02T12:00:00Z")
                           :tick-ms 60000}))]
      (try
        (let [newer (.getByText screen "Next day")
              older (.getByText screen "Morning")
              dividers (array-seq
                        (.querySelectorAll (.-container view)
                                           ".entry-gap-divider"))]
          (is (= 2 (count dividers)))
          (is (= 4 (.compareDocumentPosition (first dividers) newer)))
          (is (= 4 (.compareDocumentPosition newer (second dividers))))
          (is (= 4 (.compareDocumentPosition (second dividers) older)))
          (is (some? (.getByText screen "179 time-weighted avg")))
          (is (some? (.getByText screen "-2/d avg change")))
          (is (some? (.getByText screen "1d")))
          (is (some? (.getByText screen "-2"))))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "omits numeric stats for non-numeric keys"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          entries [{:id "m1"
                    :timestamp "2026-09-01T00:00:00Z"
                    :description "First"
                    :data {:mood "calm"}}
                   {:id "m2"
                    :timestamp "2026-09-02T00:00:00Z"
                    :description "Second"
                    :data {:mood "happy"}}]
          view (render ($ ui/entries-by-key-view
                          {:entries entries
                           :initial-expanded-key "mood"
                           :now-fn (fn [] "2026-09-02T12:00:00Z")
                           :tick-ms 60000}))]
      (try
        (is (nil? (.queryByText screen #"time-weighted avg")))
        (is (nil? (.queryByText screen #"avg change")))
        (finally
          ((js/goog.object.get view "unmount")))))))

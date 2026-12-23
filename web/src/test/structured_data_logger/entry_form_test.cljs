(ns structured-data-logger.entry-form-test
  (:require [cljs.test :refer [deftest is testing]]
            [helix.core :refer [$]]
            [structured-data-logger.test-support]
            [structured-data-logger.entry-form :as entry-form]))

(deftest parse-val-test
  (testing "parse-val correctly handles integer, float, and string values"
    (is (= 42 (entry-form/parse-val "42")))
    (is (= -7 (entry-form/parse-val "-7")))
    (is (= 0 (entry-form/parse-val "0")))
    (is (= 3.14 (entry-form/parse-val "3.14")))
    (is (= -0.5 (entry-form/parse-val "-0.5")))
    (is (= "normal" (entry-form/parse-val "normal")))
    (is (= "120/80" (entry-form/parse-val "120/80")))
    (is (= "hello world" (entry-form/parse-val "  hello world  ")))))

(deftest entry-form-subcomponents-test
  (testing "EntryKvRow and EntryAddField are exposed as decomposed components"
    (is (fn? entry-form/entry-kv-row))
    (is (fn? entry-form/entry-add-field)))

  (testing "EntryKvRow renders inputs and triggers callbacks"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          changed (atom nil)
          removed (atom nil)
          view (render ($ entry-form/entry-kv-row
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
          (.click fire-event (.getByText screen entry-form/close-symbol))
          (is (= 0 @removed)))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "EntryAddField renders and triggers on-add"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          added (atom false)
          view (render ($ entry-form/entry-add-field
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
          view (render ($ entry-form/entry-add-field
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
          view (render ($ entry-form/entry-add-field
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
          view (render ($ entry-form/entry-add-field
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
          view (render ($ entry-form/entry-add-field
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

  (testing "entry-form has Save button in header row and no Cancel button"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ entry-form/entry-form
                          {:initial-entry nil
                           :all-entries []
                           :on-save (fn [_])}))]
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
          ((js/goog.object.get view "unmount")))))))

(deftest chip-scale-test
  (testing "chip-scale-class scales from chip-scale-1 down to chip-scale-5"
    (is (= "chip-scale-1" (entry-form/chip-scale-class 0 5)))
    (is (= "chip-scale-2" (entry-form/chip-scale-class 1 5)))
    (is (= "chip-scale-3" (entry-form/chip-scale-class 2 5)))
    (is (= "chip-scale-4" (entry-form/chip-scale-class 3 5)))
    (is (= "chip-scale-5" (entry-form/chip-scale-class 4 5))))

  (testing "suggested key chips span from larger to smaller scale classes"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          entries [{:id "1" :timestamp "2026-09-01T10:00:00Z"
                    :description "test 1" :data {:alpha 1 :beta 2 :gamma 3}}
                   {:id "2" :timestamp "2026-09-02T10:00:00Z"
                    :description "test 2" :data {:alpha 1 :beta 2}}]
          view (render ($ entry-form/entry-add-field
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

(deftest entry-form-initial-key-test
  (testing "entry-form prepopulates new-key-name and focuses value when initial-key is given"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ entry-form/entry-form
                          {:initial-key "food"
                           :all-entries []
                           :on-save (fn [_])}))]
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
          view (render ($ entry-form/entry-form
                          {:all-entries []
                           :on-save (fn [_])}))]
      (try
        (let [val-input (.getByPlaceholderText
                         screen "Value (numeric, text)")]
          (is (not= val-input (.-activeElement js/document))))
        (finally
          ((js/goog.object.get view "unmount")))))))

(deftest value-input-mode-test
  (let [entries [{:id "1" :timestamp "2026-09-01T10:00:00Z"
                  :description "a"
                  :data {:weight 180.5 :pills "aspirin" :bp "120/80"
                         :blood-pressure "118/78" :mood 4}}
                 {:id "2" :timestamp "2026-09-02T10:00:00Z"
                  :description "b"
                  :data {:weight "181" :pills "ibuprofen"
                         :mood "good"}}]]
    (testing "defaults to decimal for blank or unknown keys"
      (is (= "decimal" (entry-form/value-input-mode entries nil)))
      (is (= "decimal" (entry-form/value-input-mode entries "")))
      (is (= "decimal" (entry-form/value-input-mode entries "unknown"))))

    (testing "returns decimal for numeric history"
      (is (= "decimal" (entry-form/value-input-mode entries "weight"))))

    (testing "returns text for non-numeric history"
      (is (= "text" (entry-form/value-input-mode entries "pills")))
      (is (= "text" (entry-form/value-input-mode entries "bp"))))

    (testing "handles mixed history by majority (ties default to decimal)"
      (is (= "decimal" (entry-form/value-input-mode entries "mood"))))

    (testing "normalizes key names via to-kebab-case"
      (is (= "text" (entry-form/value-input-mode entries "Blood Pressure"))))

    (testing "entry-kv-row sets inputMode from key history"
      (let [rtl (js/require "@testing-library/react")
            render (.-render rtl)
            screen (.-screen rtl)
            view-num (render ($ entry-form/entry-kv-row
                                {:idx 0
                                 :item {:key "weight" :val "180"}
                                 :all-entries entries
                                 :on-change (fn [_ _ _])
                                 :on-remove (fn [_])}))
            val-num (.getByPlaceholderText screen "Value")]
        (try
          (is (= "decimal" (.getAttribute val-num "inputmode")))
          (finally
            ((js/goog.object.get view-num "unmount")))))
      (let [rtl (js/require "@testing-library/react")
            render (.-render rtl)
            screen (.-screen rtl)
            view-txt (render ($ entry-form/entry-kv-row
                                {:idx 0
                                 :item {:key "pills" :val "aspirin"}
                                 :all-entries entries
                                 :on-change (fn [_ _ _])
                                 :on-remove (fn [_])}))
            val-txt (.getByPlaceholderText screen "Value")]
        (try
          (is (= "text" (.getAttribute val-txt "inputmode")))
          (finally
            ((js/goog.object.get view-txt "unmount"))))))

    (testing "entry-add-field sets inputMode from new-key-name history"
      (let [rtl (js/require "@testing-library/react")
            render (.-render rtl)
            screen (.-screen rtl)
            view-def (render ($ entry-form/entry-add-field
                                {:all-entries entries
                                 :new-key-name ""
                                 :set-new-key-name (fn [_])
                                 :new-key-val ""
                                 :set-new-key-val (fn [_])
                                 :on-add (fn [])}))
            val-def (.getByPlaceholderText screen "Value (numeric, text)")]
        (try
          (is (= "decimal" (.getAttribute val-def "inputmode")))
          (finally
            ((js/goog.object.get view-def "unmount")))))
      (let [rtl (js/require "@testing-library/react")
            render (.-render rtl)
            screen (.-screen rtl)
            view-txt (render ($ entry-form/entry-add-field
                                {:all-entries entries
                                 :new-key-name "pills"
                                 :set-new-key-name (fn [_])
                                 :new-key-val ""
                                 :set-new-key-val (fn [_])
                                 :on-add (fn [])}))
            val-txt (.getByPlaceholderText screen "Value (numeric, text)")]
        (try
          (is (= "text" (.getAttribute val-txt "inputmode")))
          (finally
            ((js/goog.object.get view-txt "unmount"))))))))

(ns structured-data-logger.entries-view-test
  (:require [cljs.test :refer [deftest is testing async]]
            [helix.core :refer [$]]
            [structured-data-logger.test-support]
            [structured-data-logger.entries-view :as entries-view]))

(deftest format-kv-test
  (testing "format-kv displays key and value with colon when value is present"
    (is (= "food: oatmeal" (entries-view/format-kv :food "oatmeal")))
    (is (= "count: 42" (entries-view/format-kv :count 42)))
    (is (= "temp: 98.6" (entries-view/format-kv :temp 98.6)))
    (is (= "active: false" (entries-view/format-kv :active false))))
  (testing "format-kv displays only key without colon when value is empty"
    (is (= "fasting" (entries-view/format-kv :fasting nil)))
    (is (= "fasting" (entries-view/format-kv :fasting "")))
    (is (= "fasting" (entries-view/format-kv :fasting "   ")))
    (is (= "tag" (entries-view/format-kv "tag" "")))))

(deftest format-kv-component-test
  (testing "format-kv-component renders a link for location keys"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ entries-view/format-kv-component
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
          view (render ($ entries-view/format-kv-component
                          {:k :food :v "oatmeal"}))]
      (try
        (is (some? (.getByText screen "food: oatmeal")))
        (finally
          ((js/goog.object.get view "unmount")))))))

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
          view (render ($ entries-view/entry-list-item
                          {:entry sample
                           :on-edit #(reset! edited %)
                           :on-delete #(reset! deleted %)}))]
      (try
        (is (nil? (.queryByText screen "Edit")))
        (is (nil? (.queryByText screen "Delete")))
        (.click fire-event (.getByText screen "Morning run"))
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
        (.click fire-event (.getByText screen "Delete"))
        (is (nil? @deleted))
        (is (some? (.getByText screen "Really?")))
        (.click fire-event js/document.body)
        (is (nil? @deleted))
        (is (nil? (.queryByText screen "Really?")))
        (is (some? (.getByText screen "Delete")))
        (.click fire-event (.getByText screen "Delete"))
        (.click fire-event (.getByText screen "Really?"))
        (is (= sample @deleted))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "entry-gap-divider renders elapsed and delta with separator"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ entries-view/entry-gap-divider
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
          view (render ($ entries-view/entry-gap-divider
                          {:elapsed-label "3h"}))]
      (try
        (let [container (.-container view)]
          (is (some? (.getByText screen "3h")))
          (is (nil? (.querySelector container ".entry-gap-sep"))))
        (finally
          ((js/goog.object.get view "unmount")))))))

(deftest entries-list-view-rtl-test
  (testing "EntriesListView renders empty state without header or Add button"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ entries-view/entries-list-view {:entries []}))]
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
          view (render ($ entries-view/entries-list-view {:entries entries}))]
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
          view (render ($ entries-view/entries-list-view {:entries entries}))]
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
            (.click fire-event pills-chip)
            (is (not (.contains (.-classList all-chip) "active")))
            (is (.contains (.-classList pills-chip) "active"))
            (is (some? (.getByText screen "Entry with pills")))
            (is (nil? (.queryByText screen "Entry with food")))
            (is (nil? (.queryByText screen "Entry with mileage")))
            (.click fire-event food-chip)
            (is (.contains (.-classList food-chip) "active"))
            (is (some? (.getByText screen "Entry with pills")))
            (is (some? (.getByText screen "Entry with food")))
            (is (nil? (.queryByText screen "Entry with mileage")))
            (.click fire-event all-chip)
            (is (.contains (.-classList all-chip) "active"))
            (is (not (.contains (.-classList pills-chip) "active")))
            (is (some? (.getByText screen "Entry with mileage")))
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
          view (render ($ entries-view/entries-list-view {:entries entries}))]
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
          ((js/goog.object.get view "unmount")))))))

(deftest entries-by-key-view-rtl-test
  (testing "shows empty notice when no keyed entries exist"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ entries-view/entries-by-key-view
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
          view (render ($ entries-view/entries-by-key-view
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
          view (render ($ entries-view/entries-by-key-view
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
            view (render ($ entries-view/entries-by-key-view
                            {:entries entries
                             :now-fn (fn [] @now-atom)
                             :tick-ms 25
                             :on-edit (fn [_])
                             :on-delete (fn [_])}))]
        (let [food-btn (.closest (.getByText screen "food") "button")]
          (.click fire-event food-btn)
          (let [since-el (.getByText screen "5s ago")
                newer (.getByText screen "Newer food entry")]
            (is (some? since-el))
            (is (some? (.closest since-el ".entry-gap-divider")))
            (is (nil? (.closest since-el ".key-group-since-latest")))
            (is (= 4 (.compareDocumentPosition since-el newer))))
          (reset! now-atom "2026-09-03T10:00:15Z")
          (js/setTimeout
           (fn []
             (try
               (is (some? (.getByText screen "15s ago")))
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
          view (render ($ entries-view/entries-by-key-view
                          {:entries entries
                           :on-add-for-key (fn [k] (reset! added-key k))}))]
      (try
        (let [add-btn (.getByRole screen "button"
                                  #js {:name "New entry with food"})
              key-el (.getByText screen "food")]
          (is (= "+" (.-textContent add-btn)))
          (is (= 4 (.compareDocumentPosition key-el add-btn)))
          (.click fire-event add-btn)
          (is (= "food" @added-key))
          (is (nil? (.queryByText screen "Meal"))))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "entries-by-key-view expands initial-expanded-key on mount"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          entries [{:id "1"
                    :timestamp "2026-09-01T10:00:00Z"
                    :description "Oatmeal entry"
                    :data {:food "oatmeal"}}]
          view (render ($ entries-view/entries-by-key-view
                          {:entries entries
                           :initial-expanded-key "food"
                           :on-edit (fn [_])
                           :on-delete (fn [_])}))]
      (try
        (let [food-btn (.closest (.getByText screen "food") "button")]
          (is (= "true" (.getAttribute food-btn "aria-expanded")))
          (is (some? (.getByText screen "Oatmeal entry"))))
        (finally
          ((js/goog.object.get view "unmount")))))))

(deftest entries-by-key-avg-interval-test
  (testing "shows median and min/max intervals when 2+ entries exist"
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
          view (render ($ entries-view/entries-by-key-view
                          {:entries entries
                           :now-fn (fn [] "2026-09-05T10:00:05Z")}))]
      (try
        (.click fire-event (.closest (.getByText screen "food") "button"))
        (is (some? (.getByText screen "5s ago")))
        (is (some? (.getByText screen "median 2d")))
        (is (some? (.getByText screen "1d\u20133d")))
        (.click fire-event (.closest (.getByText screen "mood") "button"))
        (is (some? (.getByText screen "4d ago")))
        (is (= 1 (count (.getAllByText screen #"^median "))))
        (finally
          ((js/goog.object.get view "unmount")))))))

(deftest entries-by-key-activity-strip-test
  (testing "renders 12-month activity strip with intensity classes"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          view (render ($ entries-view/entries-by-key-view
                          {:entries [{:id "1"
                                      :timestamp "2026-09-01T10:00:00Z"
                                      :description "First"
                                      :data {:food "oatmeal"}}
                                     {:id "2"
                                      :timestamp "2026-09-15T10:00:00Z"
                                      :description "Second"
                                      :data {:food "salad"}}]
                           :initial-expanded-key "food"
                           :now-fn (fn [] "2026-09-20T10:00:00Z")}))]
      (try
        (let [cells (array-seq
                     (.querySelectorAll (.-container view)
                                        ".activity-cell"))
              last-cell (last cells)]
          (is (= 12 (count cells)))
          (is (= "2026-09: 2 entries" (.getAttribute last-cell "title")))
          (is (not (.contains (.-classList last-cell) "activity-cell-0"))))
        (finally
          ((js/goog.object.get view "unmount")))))))

(deftest entries-by-key-sparkline-test
  (testing "renders SVG sparkline and min/max/latest for 2+ numeric entries"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ entries-view/entries-by-key-view
                          {:entries [{:id "w1"
                                      :timestamp "2026-09-01T00:00:00Z"
                                      :description "First"
                                      :data {:weight 180}}
                                     {:id "w2"
                                      :timestamp "2026-09-02T00:00:00Z"
                                      :description "Second"
                                      :data {:weight 175}}]
                           :initial-expanded-key "weight"
                           :now-fn (fn [] "2026-09-03T00:00:00Z")}))]
      (try
        (is (some? (.querySelector (.-container view) ".sparkline-svg")))
        (is (some? (.querySelector (.-container view) ".sparkline-line")))
        (is (some? (.getByText screen "min 175")))
        (is (some? (.getByText screen "max 180")))
        (is (some? (.getByText screen "latest 175")))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "omits sparkline for non-numeric keys"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          view (render ($ entries-view/entries-by-key-view
                          {:entries [{:id "m1"
                                      :timestamp "2026-09-01T00:00:00Z"
                                      :description "First"
                                      :data {:mood "calm"}}
                                     {:id "m2"
                                      :timestamp "2026-09-02T00:00:00Z"
                                      :description "Second"
                                      :data {:mood "happy"}}]
                           :initial-expanded-key "mood"
                           :now-fn (fn [] "2026-09-03T00:00:00Z")}))]
      (try
        (is (nil? (.querySelector (.-container view) ".sparkline-svg")))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "toggles Values and Delta and defaults monotonic counters to Delta"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          view (render ($ entries-view/entries-by-key-view
                          {:entries [{:id "w1"
                                      :timestamp "2026-09-01T00:00:00Z"
                                      :description "First"
                                      :data {:weight 180}}
                                     {:id "w2"
                                      :timestamp "2026-09-02T00:00:00Z"
                                      :description "Second"
                                      :data {:weight 182}}
                                     {:id "w3"
                                      :timestamp "2026-09-03T00:00:00Z"
                                      :description "Third"
                                      :data {:weight 179}}]
                           :initial-expanded-key "weight"
                           :now-fn (fn [] "2026-09-04T00:00:00Z")}))]
      (try
        (is (some? (.getByText screen "latest 179")))
        (is (nil? (.querySelector (.-container view) ".sparkline-zero")))
        (.click fire-event (.getByRole screen "button" #js {:name "Delta"}))
        (is (some? (.getByText screen "min -3")))
        (is (some? (.getByText screen "max +2")))
        (is (some? (.getByText screen "latest -3")))
        (is (some? (.querySelector (.-container view) ".sparkline-zero")))
        (.click fire-event (.querySelector (.-container view) ".sparkline-svg"))
        (is (some? (.getByText screen "latest 179")))
        (.click fire-event (.querySelector (.-container view) ".sparkline-svg"))
        (is (some? (.getByText screen "latest -3")))
        (finally
          ((js/goog.object.get view "unmount")))))

    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ entries-view/entries-by-key-view
                          {:entries [{:id "o1"
                                      :timestamp "2026-09-01T00:00:00Z"
                                      :description "First"
                                      :data {:bolt-odometer 1000}}
                                     {:id "o2"
                                      :timestamp "2026-09-02T00:00:00Z"
                                      :description "Second"
                                      :data {:bolt-odometer 1050}}
                                     {:id "o3"
                                      :timestamp "2026-09-03T00:00:00Z"
                                      :description "Third"
                                      :data {:bolt-odometer 1120}}]
                           :initial-expanded-key "bolt-odometer"
                           :now-fn (fn [] "2026-09-04T00:00:00Z")}))]
      (try
        (is (some? (.getByText screen "min +50")))
        (is (some? (.getByText screen "max +70")))
        (is (some? (.getByText screen "latest +70")))
        (finally
          ((js/goog.object.get view "unmount")))))))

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
          view (render ($ entries-view/entries-by-key-view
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
          (is (some? (.getByText screen "avg 179")))
          (is (some? (.getByText screen "-2/d")))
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
          view (render ($ entries-view/entries-by-key-view
                          {:entries entries
                           :initial-expanded-key "mood"
                           :now-fn (fn [] "2026-09-02T12:00:00Z")
                           :tick-ms 60000}))]
      (try
        (is (nil? (.queryByText screen #"^avg ")))
        (is (nil? (.queryByText screen #"/d$")))
        (finally
          ((js/goog.object.get view "unmount")))))))

(deftest entries-list-view-pagination-and-search-test
  (let [rtl (js/require "@testing-library/react")
        render (.-render rtl)
        screen (.-screen rtl)
        fire-event (.-fireEvent rtl)
        entries [{:id "e1"
                  :timestamp "2026-09-01T10:00:00Z"
                  :description "Alpha note"
                  :data {:tag "a"}}
                 {:id "e2"
                  :timestamp "2026-09-02T10:00:00Z"
                  :description "Beta note"
                  :data {:tag "b"}}
                 {:id "e3"
                  :timestamp "2026-09-03T10:00:00Z"
                  :description "Gamma note"
                  :data {:tag "c"}}
                 {:id "e4"
                  :timestamp "2026-09-04T10:00:00Z"
                  :description "Delta note"
                  :data {:tag "d"}}
                 {:id "e5"
                  :timestamp "2026-09-05T10:00:00Z"
                  :description "Epsilon note"
                  :data {:tag "e"}}]]
    (testing "paginates entries with Show more button"
      (let [view (render ($ entries-view/entries-list-view
                            {:entries entries
                             :page-size 2}))]
        (try
          (let [container (.-container view)]
            (is (= 2 (.-length (.querySelectorAll container ".entry-list-item"))))
            (let [btn (.getByText screen "More (3)")]
              (.click fire-event btn))
            (is (= 4 (.-length (.querySelectorAll container ".entry-list-item"))))
            (let [btn (.getByText screen "More (1)")]
              (.click fire-event btn))
            (is (= 5 (.-length (.querySelectorAll container ".entry-list-item"))))
            (is (nil? (.queryByText screen #"^More \("))))
          (finally
            ((js/goog.object.get view "unmount"))))))

    (testing "search input filters entries and resets pagination"
      (let [view (render ($ entries-view/entries-list-view
                            {:entries entries
                             :page-size 2}))]
        (try
          (let [container (.-container view)
                input (.getByPlaceholderText screen "Search entries...")]
            (.click fire-event (.getByText screen "More (3)"))
            (is (= 4 (.-length (.querySelectorAll container ".entry-list-item"))))
            (.change fire-event input #js {:target #js {:value "Alpha"}})
            (is (= 1 (.-length (.querySelectorAll container ".entry-list-item"))))
            (is (some? (.getByText screen "Alpha note")))
            (.change fire-event input #js {:target #js {:value ""}})
            (is (= 2 (.-length (.querySelectorAll container ".entry-list-item")))))
          (finally
            ((js/goog.object.get view "unmount"))))))

    (testing "Show all button expands all remaining entries"
      (let [view (render ($ entries-view/entries-list-view
                            {:entries entries
                             :page-size 2}))]
        (try
          (let [container (.-container view)]
            (is (= 2 (.-length (.querySelectorAll container ".entry-list-item"))))
            (.click fire-event (.getByText screen "All"))
            (is (= 5 (.-length (.querySelectorAll container ".entry-list-item"))))
            (is (nil? (.queryByText screen #"^More \(")))
            (is (nil? (.queryByText screen "All"))))
          (finally
            ((js/goog.object.get view "unmount"))))))))

(deftest entries-by-key-view-pagination-test
  (testing "paginates expanded key group with Show more button"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          entries [{:id "k1"
                    :timestamp "2026-09-01T10:00:00Z"
                    :description "First"
                    :data {:weight 180}}
                   {:id "k2"
                    :timestamp "2026-09-02T10:00:00Z"
                    :description "Second"
                    :data {:weight 179}}
                   {:id "k3"
                    :timestamp "2026-09-03T10:00:00Z"
                    :description "Third"
                    :data {:weight 178}}
                   {:id "k4"
                    :timestamp "2026-09-04T10:00:00Z"
                    :description "Fourth"
                    :data {:weight 177}}]
          view (render ($ entries-view/entries-by-key-view
                          {:entries entries
                           :initial-expanded-key "weight"
                           :now-fn (fn [] "2026-09-04T12:00:00Z")
                           :tick-ms 60000
                           :page-size 2}))]
      (try
        (let [container (.-container view)]
          (is (= 2 (.-length (.querySelectorAll container ".entry-list-item"))))
          (.click fire-event (.getByText screen "More (2)"))
          (is (= 4 (.-length (.querySelectorAll container ".entry-list-item"))))
          (is (nil? (.queryByText screen #"^More \("))))
        (finally
          ((js/goog.object.get view "unmount"))))))

  (testing "Show all button expands all entries in key group"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          entries [{:id "k1"
                    :timestamp "2026-09-01T10:00:00Z"
                    :description "First"
                    :data {:weight 180}}
                   {:id "k2"
                    :timestamp "2026-09-02T10:00:00Z"
                    :description "Second"
                    :data {:weight 179}}
                   {:id "k3"
                    :timestamp "2026-09-03T10:00:00Z"
                    :description "Third"
                    :data {:weight 178}}
                   {:id "k4"
                    :timestamp "2026-09-04T10:00:00Z"
                    :description "Fourth"
                    :data {:weight 177}}]
          view (render ($ entries-view/entries-by-key-view
                          {:entries entries
                           :initial-expanded-key "weight"
                           :now-fn (fn [] "2026-09-04T12:00:00Z")
                           :tick-ms 60000
                           :page-size 2}))]
      (try
        (let [container (.-container view)]
          (is (= 2 (.-length (.querySelectorAll container ".entry-list-item"))))
          (.click fire-event (.getByText screen "All"))
          (is (= 4 (.-length (.querySelectorAll container ".entry-list-item"))))
          (is (nil? (.queryByText screen "All"))))
        (finally
          ((js/goog.object.get view "unmount")))))))

(deftest numeric-sparkline-window-test
  (testing "sparkline reflects only entries currently shown by pager"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          entries [{:id "w1"
                    :timestamp "2026-09-01T00:00:00Z"
                    :description "First"
                    :data {:weight 10}}
                   {:id "w2"
                    :timestamp "2026-09-02T00:00:00Z"
                    :description "Second"
                    :data {:weight 200}}
                   {:id "w3"
                    :timestamp "2026-09-03T00:00:00Z"
                    :description "Third"
                    :data {:weight 50}}
                   {:id "w4"
                    :timestamp "2026-09-04T00:00:00Z"
                    :description "Fourth"
                    :data {:weight 60}}]
          view (render ($ entries-view/entries-by-key-view
                          {:entries entries
                           :initial-expanded-key "weight"
                           :now-fn (fn [] "2026-09-05T12:00:00Z")
                           :tick-ms 60000
                           :page-size 2}))]
      (try
        (is (some? (.getByText screen "min 50")))
        (is (some? (.getByText screen "max 60")))
        (is (some? (.getByText screen "latest 60")))
        (is (nil? (.queryByText screen #"Last ")))
        (.click fire-event (.getByText screen "All"))
        (is (some? (.getByText screen "min 10")))
        (is (some? (.getByText screen "max 200")))
        (is (some? (.getByText screen "latest 60")))
        (finally
          ((js/goog.object.get view "unmount")))))))

(deftest single-active-entry-actions-test
  (testing "clicking another entry hides edit/delete buttons on others"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          entries [{:id "e1"
                    :timestamp "2026-09-01T10:00:00Z"
                    :description "First"}
                   {:id "e2"
                    :timestamp "2026-09-02T10:00:00Z"
                    :description "Second"}]
          view (render ($ entries-view/entries-list-view {:entries entries}))]
      (try
        (.click fire-event (.getByText screen "First"))
        (is (= 1 (.-length (.getAllByText screen "Edit"))))
        (.click fire-event (.getByText screen "Second"))
        (is (= 1 (.-length (.getAllByText screen "Edit"))))
        (.click fire-event (.getByText screen "Second"))
        (is (nil? (.queryByText screen "Edit")))
        (finally
          ((js/goog.object.get view "unmount")))))))

(ns structured-data-logger.core-test
  (:require [cljs.test :refer [deftest is testing]]
            [structured-data-logger.core :as sut]))

(deftest entry-creation-test
  (testing "create-entry produces structured entry with defaults"
    (let [e (sut/create-entry {:description "Took aspirin"
                               :data {:pills "aspirin" :qty 2}})]
      (is (string? (:id e)))
      (is (string? (:timestamp e)))
      (is (= "Took aspirin" (:description e)))
      (is (= "aspirin" (get-in e [:data :pills])))
      (is (= 2 (get-in e [:data :qty]))))))

(deftest to-kebab-case-test
  (testing "to-kebab-case formats strings to lower-kebab-case"
    (is (= "blood-pressure" (sut/to-kebab-case "Blood Pressure")))
    (is (= "blood-pressure" (sut/to-kebab-case "BloodPressure")))
    (is (= "blood-pressure" (sut/to-kebab-case "blood_pressure")))
    (is (= "blood-pressure" (sut/to-kebab-case "blood-pressure")))
    (is (= "mileage" (sut/to-kebab-case "Mileage")))
    (is (= "heart-rate-bpm" (sut/to-kebab-case "heartRateBpm")))
    (is (= "foo-bar" (sut/to-kebab-case "  foo   bar  ")))
    (is (= "pill-count" (sut/to-kebab-case "Pill_Count")))
    (is (= "item-123" (sut/to-kebab-case "item 123")))
    (is (= "" (sut/to-kebab-case "")))
    (is (= "" (sut/to-kebab-case nil))))

  (testing "format-key-input allows typing hyphens and lower-cases input"
    (is (= "blood-" (sut/format-key-input "blood-")))
    (is (= "blood-" (sut/format-key-input "Blood-")))
    (is (= "blood-" (sut/format-key-input "blood--")))
    (is (= "blood-" (sut/format-key-input "blood---")))
    (is (= "blood-sugar" (sut/format-key-input "blood--sugar")))
    (is (= "blood-" (sut/format-key-input "blood ")))
    (is (= "blood-pressure" (sut/format-key-input "Blood-Pressure")))
    (is (= "pill-" (sut/format-key-input "Pill_")))))

(deftest kv-analytics-test
  (let [sample-entries
        [{:id "1"
          :timestamp "2026-09-10T08:00:00Z"
          :description "Breakfast"
          :data {:food "oatmeal" :calories 250 :mood "good"}}
         {:id "2"
          :timestamp "2026-09-11T08:00:00Z"
          :description "Lunch"
          :data {:food "salad" :calories 350}}
         {:id "3"
          :timestamp "2026-09-12T08:00:00Z"
          :description "Dinner"
          :data {:food "oatmeal" :pills "aspirin"}}]]

    (testing "recent-keys returns keys ordered by most recent use"
      (is (= [:food :pills :calories :mood]
             (sut/recent-keys sample-entries))))

    (testing "common-keys returns keys ordered by occurrence frequency"
      (is (= [:food :calories :mood :pills]
             (sut/common-keys sample-entries))))

    (testing "recent-values returns values ordered by recency for a key"
      (is (= ["oatmeal" "salad"]
             (sut/recent-values sample-entries :food))))

    (testing "common-values returns values ordered by frequency for a key"
      (is (= ["oatmeal" "salad"]
             (sut/common-values sample-entries :food))))

    (testing "all-known-keys returns string names of all recorded keys"
      (is (= ["food" "pills" "calories" "mood"]
             (sut/all-known-keys sample-entries))))

    (testing "all-known-values returns string values for key"
      (is (= ["oatmeal" "salad"]
             (sut/all-known-values sample-entries :food))))

    (testing (str "recent-values, common-values, and all-known-values "
                  "exclude blank/nil values")
      (let [entries-with-blanks [{:id "1"
                                  :timestamp "2026-09-01T10:00:00Z"
                                  :data {:food "oatmeal"
                                         :fasting nil
                                         :tag ""
                                         :notes "   "}}
                                 {:id "2"
                                  :timestamp "2026-09-02T10:00:00Z"
                                  :data {:food ""
                                         :fasting nil
                                         :tag "vip"
                                         :notes ""}}]]
        (is (= ["oatmeal"] (sut/recent-values entries-with-blanks :food)))
        (is (= [] (sut/recent-values entries-with-blanks :fasting)))
        (is (= ["vip"] (sut/recent-values entries-with-blanks :tag)))
        (is (= ["oatmeal"] (sut/common-values entries-with-blanks :food)))
        (is (= [] (sut/common-values entries-with-blanks :fasting)))
        (is (= ["vip"] (sut/all-known-values entries-with-blanks :tag)))))

    (testing "blended-keys blends recent and frequently used keys"
      (let [blended (sut/blended-keys sample-entries)]
        (is (vector? blended))
        (is (= (set [:food :pills :calories :mood]) (set blended)))
        (is (= :food (first blended)))))

    (testing "filter-entries-by-keys filters entries by matching keys"
      (let [entries [{:id "1" :data {:pills "aspirin"}}
                     {:id "2" :data {:food "apple"}}
                     {:id "3" :data {:mileage 10}}]]
        (is (= entries (sut/filter-entries-by-keys entries #{})))
        (is (= entries (sut/filter-entries-by-keys entries [])))
        (is (= [(:id (first entries))]
               (mapv :id (sut/filter-entries-by-keys entries #{:pills}))))
        (is (= ["1" "2"]
               (mapv :id (sut/filter-entries-by-keys entries
                                                     #{"pills" "food"}))))
        (is (= [] (sut/filter-entries-by-keys entries #{:unknown})))))))

(deftest stats-and-sci-test
  (let [numbers [10 20 30 40 50]]
    (testing "average calculation"
      (is (= 30.0 (sut/average numbers))))

    (testing "stddev calculation"
      (let [sd (sut/stddev numbers)]
        (is (> sd 14.1))
        (is (< sd 14.2)))))

  (testing "SCI evaluation with entries binding"
    (let [entries [{:id "1" :timestamp "2026-09-10T10:00:00Z"
                    :description "A" :data {:miles 10}}
                   {:id "2" :timestamp "2026-09-10T11:00:00Z"
                    :description "B" :data {:miles 20}}]
          res (sut/eval-sci
               "(reduce + (map #(get-in % [:data :miles]) entries))"
               {:entries entries})]
      (is (= 30 (:result res)))
      (is (nil? (:error res))))
    (let [res (sut/eval-sci "(to-kebab-case \"Blood Pressure\")" {})]
      (is (= "blood-pressure" (:result res)))
      (is (nil? (:error res))))
    (let [res (sut/eval-sci "(format-coordinates 37.7749 -122.4194)" {})]
      (is (= "37.774900, -122.419400" (:result res)))
      (is (nil? (:error res))))
    (let [res (sut/eval-sci "(parse-coordinates \"37.7749, -122.4194\")" {})]
      (is (= [37.7749 -122.4194] (:result res)))
      (is (nil? (:error res))))
    (let [res (sut/eval-sci
               (str "(int (haversine-distance 37.7749 -122.4194 "
                    "34.0522 -118.2437))")
               {})]
      (is (= 559 (:result res)))
      (is (nil? (:error res))))))

(deftest datetime-conversion-test
  (testing (str "to-local-datetime-input formats for HTML5 datetime-local "
                "with seconds")
    (let [formatted (sut/to-local-datetime-input "2026-09-13T12:00:00Z")]
      (is (string? formatted))
      (is (re-matches #"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}$" formatted))))

  (testing "from-local-datetime-input parses back to ISO UTC string"
    (let [iso-str (sut/from-local-datetime-input "2026-09-13T12:00")]
      (is (string? iso-str))
      (is (re-matches #"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}.*" iso-str))))

  (testing (str "format-local-datetime formats UTC timestamp into local "
                "display string with seconds")
    (let [formatted (sut/format-local-datetime "2026-09-13T12:00:00Z")]
      (is (string? formatted))
      (is (re-matches #"^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$" formatted)))
    (is (= "" (sut/format-local-datetime "")))
    (is (= "" (sut/format-local-datetime nil)))))

(deftest sync-reconciliation-test
  (testing "apply-transactions handles puts and deletes"
    (let [e1 {:id "1" :timestamp "2026-09-10T10:00:00Z" :description "One"}
          e2 {:id "2" :timestamp "2026-09-10T11:00:00Z" :description "Two"}
          tx-put-1 {:op "put" :entry e1 :tx-id 1}
          tx-put-2 {:op "put" :entry e2 :tx-id 2}
          tx-del-1 {:op "delete" :id "1" :tx-id 3}
          res1 (sut/apply-transactions [] [tx-put-1 tx-put-2])
          res2 (sut/apply-transactions res1 [tx-del-1])]
      (is (= 2 (count res1)))
      (is (= ["1" "2"] (mapv :id res1)))
      (is (= 1 (count res2)))
      (is (= "2" (:id (first res2))))))

  (testing "reconcile-client-state retains concurrent in-flight edits"
    (let [base-entry {:id "e1" :timestamp "2026-09-10T10:00:00Z"
                      :description "Base"}
          ;; Client sent op1 for e1
          op1 {:client-tx-id "c-1" :op "put" :entry base-entry}
          ;; While sync in flight, client edited e2 locally
          e2-edit {:id "e2" :timestamp "2026-09-10T12:00:00Z"
                   :description "Created during sync"}
          op2 {:client-tx-id "c-2" :op "put" :entry e2-edit}
          ;; Server returns transaction for op1 plus a remote tx for e3
          e3-remote {:id "e3" :timestamp "2026-09-10T11:00:00Z"
                     :description "From peer device"}
          server-txs [{:tx-id 1 :client-tx-id "c-1" :op "put"
                       :entry base-entry}
                      {:tx-id 2 :client-tx-id "peer-1" :op "put"
                       :entry e3-remote}]
          reconciled (sut/reconcile-client-state
                      {:entries [base-entry e2-edit]
                       :pending-ops [op1 op2]
                       :in-flight-ops [op1]
                       :received-txs server-txs})]
      ;; op1 acknowledged, op2 still pending
      (is (= 1 (count (:pending-ops reconciled))))
      (is (= "c-2" (:client-tx-id (first (:pending-ops reconciled)))))
      ;; Entries contains base-entry, e3-remote from server, and e2-edit
      (is (= 3 (count (:entries reconciled))))
      (is (= #{"e1" "e2" "e3"}
             (set (map :id (:entries reconciled)))))))

  (testing "reconcile-client-state does not duplicate on full replay from tx 0"
    (let [e1 {:id "1" :timestamp "2026-09-10T10:00:00Z" :description "One"}
          e2 {:id "2" :timestamp "2026-09-10T11:00:00Z" :description "Two"}
          full-txs [{:tx-id 1 :op "put" :entry e1}
                    {:tx-id 2 :op "put" :entry e2}]
          reconciled (sut/reconcile-client-state
                      {:entries [e1 e2]
                       :pending-ops []
                       :in-flight-ops []
                       :received-txs full-txs})]
      (is (= 2 (count (:entries reconciled))))
      (is (= ["1" "2"] (mapv :id (:entries reconciled)))))))

(deftest prepare-sync-payload-test
  (testing "prepare-sync-payload uses last-tx-id for incremental sync"
    (is (= {:since-tx-id 5 :operations []}
           (sut/prepare-sync-payload {:last-tx-id 5 :pending-ops []}))))
  (testing "prepare-sync-payload forces 0 when reset or force-since-tx-id is 0"
    (is (= {:since-tx-id 0 :operations []}
           (sut/prepare-sync-payload {:last-tx-id 5
                                     :pending-ops []
                                     :force-since-tx-id 0})))
    (is (= {:since-tx-id 0 :operations []}
           (sut/prepare-sync-payload {:last-tx-id nil :pending-ops []})))))

(deftest sort-entries-descending-test
  (testing (str "sort-entries-descending orders entries newest first "
                "and removes invalid entries")
    (let [e1 {:id "1" :timestamp "2026-09-01T10:00:00Z" :description "Older"}
          e2 {:id "2" :timestamp "2026-09-15T10:00:00Z" :description "Newer"}
          e-invalid {:description "No id"}
          res (sut/sort-entries-descending [e1 nil e-invalid e2])]
      (is (= ["2" "1"] (mapv :id res))))))

(deftest email-validation-test
  (testing "valid-email? identifies valid and invalid email addresses"
    (is (true? (sut/valid-email? "user@example.com")))
    (is (true? (sut/valid-email? "alice.smith+tag@sub.domain.org")))
    (is (false? (sut/valid-email? "plainuser")))
    (is (false? (sut/valid-email? "user@")))
    (is (false? (sut/valid-email? "@example.com")))
    (is (false? (sut/valid-email? "user@example")))
    (is (false? (sut/valid-email? "")))
    (is (false? (sut/valid-email? nil)))))

(deftest blank-and-invalid-entry-test
  (testing "valid-entry? validates required fields"
    (is (false? (sut/valid-entry? nil)))
    (is (false? (sut/valid-entry? {})))
    (is (false? (sut/valid-entry? {:id "1"})))
    (is (false? (sut/valid-entry? {:id "1" :timestamp ""})))
    (is (false? (sut/valid-entry? {:id "" :timestamp "2026-09-17T00:00:00Z"})))
    (is (true? (sut/valid-entry? {:id "1" :timestamp "2026-09-17T00:00:00Z"}))))

  (testing "apply-transaction discards puts with nil or invalid entries"
    (is (= [] (sut/apply-transaction [] {:op "put" :entry nil})))
    (is (= [] (sut/apply-transaction [] {:op "put" :entry {}})))
    (is (= [] (sut/apply-transaction [nil {}] {:op "delete" :id nil}))))

  (testing "reconcile-client-state purges blank entries and prevents revival"
    (let [res (sut/reconcile-client-state
               {:entries [nil {}]
                :pending-ops []
                :in-flight-ops []
                :received-txs [{:op "put" :entry nil}]})]
      (is (= [] (:entries res))))))

(deftest sync-settings-dirty-test
  (testing (str "sync-settings-dirty? detects differences between form state "
                "and saved config")
    (let [saved {:user-id "dev-1"
                 :username "alice@example.com"
                 :password "secret"}]
      (is (false? (sut/sync-settings-dirty? saved saved)))
      (is (false? (sut/sync-settings-dirty? saved {:user-id "dev-1"
                                                   :username "alice@example.com"
                                                   :password "secret"})))
      (is (true? (sut/sync-settings-dirty? saved {:user-id "dev-2"
                                                  :username "alice@example.com"
                                                  :password "secret"})))
      (is (true? (sut/sync-settings-dirty? saved {:user-id "dev-1"
                                                  :username "bob@example.com"
                                                  :password "secret"})))
      (is (true? (sut/sync-settings-dirty? saved {:user-id "dev-1"
                                                  :username "alice@example.com"
                                                  :password "newsecret"})))
      (is (false? (sut/sync-settings-dirty? nil {:user-id ""
                                                 :username ""
                                                 :password ""}))))))

(deftest context-path-test
  (testing "resolve-base-path handles prod (/journal/) and local dev (/)"
    (is (= "/journal/" (sut/resolve-base-path "/journal/")))
    (is (= "/journal/" (sut/resolve-base-path "/journal/index.html")))
    (is (= "/journal/" (sut/resolve-base-path "/journal")))
    (is (= "/" (sut/resolve-base-path "/")))
    (is (= "/" (sut/resolve-base-path "/index.html")))
    (is (= "/" (sut/resolve-base-path "")))))

(deftest tab-routing-test
  (testing "tab->hash maps tabs to anchors"
    (is (= "#entries" (sut/tab->hash :entries)))
    (is (= "#new" (sut/tab->hash :new)))
    (is (= "#dashboard" (sut/tab->hash :dashboard)))
    (is (= "#settings" (sut/tab->hash :settings)))
    (is (= "#entries" (sut/tab->hash nil)))
    (is (= "#entries" (sut/tab->hash :unknown))))

  (testing "hash->tab maps url anchors to tab keywords"
    (is (= :entries (sut/hash->tab "#entries")))
    (is (= :new (sut/hash->tab "#new")))
    (is (= :dashboard (sut/hash->tab "#dashboard")))
    (is (= :settings (sut/hash->tab "#settings")))
    (is (= :entries (sut/hash->tab "entries")))
    (is (= :keys (sut/hash->tab "keys")))
    (is (= :keys (sut/hash->tab "#keys")))
    (is (= "#keys" (sut/tab->hash :keys)))
    (is (= :new (sut/hash->tab "new")))
    (is (= :dashboard (sut/hash->tab "dashboard")))
    (is (= :settings (sut/hash->tab "settings")))
    (is (= :entries (sut/hash->tab "#")))
    (is (= :entries (sut/hash->tab "")))
    (is (= :entries (sut/hash->tab nil)))
    (is (= :entries (sut/hash->tab "#unknown"))))

  (testing "normalize-default-tab validates tab keywords and strings"
    (is (= :entries (sut/normalize-default-tab :entries)))
    (is (= :keys (sut/normalize-default-tab :keys)))
    (is (= :new (sut/normalize-default-tab :new)))
    (is (= :dashboard (sut/normalize-default-tab :dashboard)))
    (is (= :settings (sut/normalize-default-tab :settings)))
    (is (= :keys (sut/normalize-default-tab "keys")))
    (is (= :entries (sut/normalize-default-tab nil)))
    (is (= :entries (sut/normalize-default-tab :unknown))))

  (testing "hash->tab uses default-tab when hash is empty or unknown"
    (is (= :keys (sut/hash->tab "" :keys)))
    (is (= :keys (sut/hash->tab nil :keys)))
    (is (= :keys (sut/hash->tab "#unknown" :keys)))
    (is (= :entries (sut/hash->tab "#entries" :keys)))))

(deftest format-coordinates-test
  (testing "format-coordinates formats lat and lon to fixed 6 decimals"
    (is (= "37.774900, -122.419400"
           (sut/format-coordinates 37.7749 -122.4194)))
    (is (= "40.712800, -74.006000"
           (sut/format-coordinates "40.7128" "-74.006")))
    (is (nil? (sut/format-coordinates nil nil)))
    (is (nil? (sut/format-coordinates "" "")))
    (is (nil? (sut/format-coordinates "not-a-number" 10)))))

(deftest parse-coordinates-test
  (testing "parse-coordinates parses coordinate strings or vectors"
    (is (= [37.7749 -122.4194]
           (sut/parse-coordinates "37.7749, -122.4194")))
    (is (= [37.7749 -122.4194]
           (sut/parse-coordinates [37.7749 -122.4194])))
    (is (nil? (sut/parse-coordinates "not a coordinate")))
    (is (nil? (sut/parse-coordinates "")))
    (is (nil? (sut/parse-coordinates nil)))))

(deftest location-key-and-link-test
  (testing "is-location-key? identifies location-related keys"
    (is (true? (sut/is-location-key? :location)))
    (is (true? (sut/is-location-key? "location")))
    (is (true? (sut/is-location-key? :gps)))
    (is (true? (sut/is-location-key? "gps")))
    (is (true? (sut/is-location-key? :coordinates)))
    (is (true? (sut/is-location-key? "coordinates")))
    (is (true? (sut/is-location-key? :geo)))
    (is (false? (sut/is-location-key? :pills)))
    (is (false? (sut/is-location-key? "mileage"))))

  (testing "make-map-link produces google maps url"
    (is (= (str "https://www.google.com/maps/search/?api=1&"
                "query=37.774900,-122.419400")
           (sut/make-map-link 37.7749 -122.4194)))
    (is (nil? (sut/make-map-link nil nil)))))

(deftest group-entries-by-key-test
  (testing "returns empty vector for nil or empty entries"
    (is (= [] (sut/group-entries-by-key nil)))
    (is (= [] (sut/group-entries-by-key []))))

  (testing "omits entries without data or with empty data"
    (let [entries [{:id "1" :timestamp "2026-09-01T10:00:00Z"
                    :description "No data"}
                   {:id "2" :timestamp "2026-09-02T10:00:00Z"
                    :description "Empty data" :data {}}]]
      (is (= [] (sut/group-entries-by-key entries)))))

  (testing "groups by normalized key, sorted using blended-keys"
    (let [entries [{:id "1" :timestamp "2026-09-01T10:00:00Z"
                    :description "Old food"
                    :data {:food "oatmeal" :mood "good"}}
                   {:id "2" :timestamp "2026-09-03T10:00:00Z"
                    :description "New food"
                    :data {:food "salad"}}
                   {:id "3" :timestamp "2026-09-02T10:00:00Z"
                    :description "Mid food & pills"
                    :data {:Food "soup" :pills "aspirin"}}
                   {:id "4" :timestamp "2026-09-04T10:00:00Z"
                    :description "No keys"
                    :data {}}]
          grouped (sut/group-entries-by-key entries)]
      (is (= ["food" "pills" "mood"] (mapv :key grouped)))
      (is (= ["2" "3" "1"]
             (mapv :id (:entries (first grouped)))))
      (is (= ["3"] (mapv :id (:entries (second grouped)))))
      (is (= ["1"] (mapv :id (:entries (nth grouped 2)))))))

  (testing "orders groups using blended-keys (recent + frequent)"
    (let [entries [{:id "1" :timestamp "2026-09-01T10:00:00Z"
                    :data {:calories 200}}
                   {:id "2" :timestamp "2026-09-02T10:00:00Z"
                    :data {:calories 300}}
                   {:id "3" :timestamp "2026-09-03T10:00:00Z"
                    :data {:food "oatmeal" :pills "aspirin"}}]
          grouped (sut/group-entries-by-key entries)]
      (is (= ["food" "calories" "pills"] (mapv :key grouped))))))

(deftest average-interval-seconds-test
  (testing "returns nil for nil, empty, or single-entry collections"
    (is (nil? (sut/average-interval-seconds nil)))
    (is (nil? (sut/average-interval-seconds [])))
    (is (nil? (sut/average-interval-seconds
               [{:id "1" :timestamp "2026-09-01T10:00:00Z"}]))))

  (testing "computes mean interval in seconds for 2+ entries"
    (is (= 172800.0
           (sut/average-interval-seconds
            [{:id "1" :timestamp "2026-09-01T10:00:00Z"}
             {:id "2" :timestamp "2026-09-03T10:00:00Z"}])))
    (is (= 172800.0
           (sut/average-interval-seconds
            [{:id "2" :timestamp "2026-09-02T10:00:00Z"}
             {:id "3" :timestamp "2026-09-05T10:00:00Z"}
             {:id "1" :timestamp "2026-09-01T10:00:00Z"}])))))

(deftest interval-stats-test
  (testing "returns nil for nil, empty, or single-entry collections"
    (is (nil? (sut/interval-stats nil)))
    (is (nil? (sut/interval-stats [])))
    (is (nil? (sut/interval-stats
               [{:id "1" :timestamp "2026-09-01T10:00:00Z"}]))))

  (testing "computes median, min, max, and count for 2+ entries"
    (is (= {:median 172800.0 :min 172800.0 :max 172800.0 :count 1}
           (sut/interval-stats
            [{:id "1" :timestamp "2026-09-01T10:00:00Z"}
             {:id "2" :timestamp "2026-09-03T10:00:00Z"}])))
    (is (= {:median 172800.0 :min 86400.0 :max 259200.0 :count 2}
           (sut/interval-stats
            [{:id "2" :timestamp "2026-09-02T10:00:00Z"}
             {:id "3" :timestamp "2026-09-05T10:00:00Z"}
             {:id "1" :timestamp "2026-09-01T10:00:00Z"}])))
    (is (= {:median 172800 :min 86400.0 :max 604800.0 :count 3}
           (sut/interval-stats
            [{:id "1" :timestamp "2026-09-01T10:00:00Z"}
             {:id "2" :timestamp "2026-09-02T10:00:00Z"}
             {:id "3" :timestamp "2026-09-04T10:00:00Z"}
             {:id "4" :timestamp "2026-09-11T10:00:00Z"}])))))

(deftest monthly-activity-buckets-test
  (testing "returns 12 chronological buckets ending at now-iso month"
    (let [entries [{:id "1" :timestamp "2025-11-01T00:00:00Z"}
                   {:id "2" :timestamp "2026-01-15T00:00:00Z"}
                   {:id "3" :timestamp "2026-12-01T00:00:00Z"}
                   {:id "4" :timestamp "2026-12-10T00:00:00Z"}]
          buckets (sut/monthly-activity-buckets
                   entries
                   "2026-12-14T00:00:00Z")]
      (is (= 12 (count buckets)))
      (is (= "2026-01" (:month (first buckets))))
      (is (= "2026-12" (:month (last buckets))))
      (is (= 1 (:count (first buckets))))
      (is (= 2 (:count (last buckets))))
      (is (= 3 (reduce + 0 (map :count buckets))))))

  (testing "handles empty entries"
    (let [buckets (sut/monthly-activity-buckets
                   []
                   "2026-12-14T00:00:00Z")]
      (is (= 12 (count buckets)))
      (is (every? (fn [b] (zero? (:count b))) buckets)))))

(deftest theme-helpers-test
  (testing "normalize-theme returns :dark, :light, or :auto"
    (is (= :dark (sut/normalize-theme :dark)))
    (is (= :dark (sut/normalize-theme "dark")))
    (is (= :light (sut/normalize-theme :light)))
    (is (= :light (sut/normalize-theme "light")))
    (is (= :auto (sut/normalize-theme :auto)))
    (is (= :auto (sut/normalize-theme "auto")))
    (is (= :auto (sut/normalize-theme nil)))
    (is (= :auto (sut/normalize-theme "unknown"))))

  (testing "next-theme cycles :auto -> :light -> :dark -> :auto"
    (is (= :light (sut/next-theme :auto)))
    (is (= :dark (sut/next-theme :light)))
    (is (= :auto (sut/next-theme :dark)))
    (is (= :light (sut/next-theme nil))))

  (testing "resolve-theme resolves :auto using prefers-dark?"
    (is (= :dark (sut/resolve-theme :dark false)))
    (is (= :light (sut/resolve-theme :light true)))
    (is (= :dark (sut/resolve-theme :auto true)))
    (is (= :light (sut/resolve-theme :auto false)))))

(deftest elapsed-duration-test
  (testing "elapsed-seconds-between computes non-negative seconds"
    (is (= 3600
           (sut/elapsed-seconds-between "2026-09-01T10:00:00Z"
                                        "2026-09-01T11:00:00Z")))
    (is (= 0
           (sut/elapsed-seconds-between "2026-09-01T10:00:00Z"
                                        "2026-09-01T10:00:00Z")))
    (is (nil?
         (sut/elapsed-seconds-between "2026-09-01T11:00:00Z"
                                      "2026-09-01T10:00:00Z")))
    (is (nil? (sut/elapsed-seconds-between nil "2026-09-01T10:00:00Z")))
    (is (nil? (sut/elapsed-seconds-between "bad" "2026-09-01T10:00:00Z"))))

  (testing "format-elapsed-duration formats top 1-2 units"
    (is (= "0s" (sut/format-elapsed-duration 0)))
    (is (= "45s" (sut/format-elapsed-duration 45)))
    (is (= "2m" (sut/format-elapsed-duration 120)))
    (is (= "2m 5s" (sut/format-elapsed-duration 125)))
    (is (= "1h" (sut/format-elapsed-duration 3600)))
    (is (= "1h 30m" (sut/format-elapsed-duration 5400)))
    (is (= "1d" (sut/format-elapsed-duration 86400)))
    (is (= "1d 1h" (sut/format-elapsed-duration 90000)))
    (is (= "2d" (sut/format-elapsed-duration 172800)))))

(deftest queue-entries-for-sync-test
  (testing "queues valid entries not already pending as put ops"
    (let [e1 {:id "e1" :timestamp "2026-11-27T10:00:00Z"
              :description "First" :data {:a 1}}
          e2 {:id "e2" :timestamp "2026-11-27T11:00:00Z"
              :description "Second" :data {:b 2}}
          invalid {:id "" :timestamp ""}
          ops (sut/queue-entries-for-sync [e1 e2 invalid] [])]
      (is (= 2 (count ops)))
      (is (every? (fn [op] (= "put" (:op op))) ops))
      (is (every? (fn [op] (string? (:client-tx-id op))) ops))
      (is (= [e1 e2]
             (mapv (fn [op]
                     (select-keys (:entry op)
                                  [:id :timestamp :description :data]))
                   ops)))))

  (testing "preserves existing pending ops and avoids duplicate puts"
    (let [e1 {:id "e1" :timestamp "2026-11-27T10:00:00Z"
              :description "First" :data {:a 1}}
          e2 {:id "e2" :timestamp "2026-11-27T11:00:00Z"
              :description "Second" :data {:b 2}}
          existing-put {:client-tx-id "tx-1" :op "put" :entry e1}
          existing-del {:client-tx-id "tx-del" :op "delete" :id "e3"}
          ops (sut/queue-entries-for-sync
               [e1 e2]
               [existing-put existing-del])]
      (is (= 3 (count ops)))
      (is (= existing-put (first ops)))
      (is (= existing-del (second ops)))
      (is (= "put" (:op (nth ops 2))))
      (is (= e2 (select-keys (:entry (nth ops 2))
                             [:id :timestamp :description :data]))))))

(deftest numeric-snapshot-stats-test
  (testing "parse-numeric-value accepts finite numbers and numeric strings"
    (is (= 180.0 (sut/parse-numeric-value 180)))
    (is (= -2.5 (sut/parse-numeric-value -2.5)))
    (is (= 180.5 (sut/parse-numeric-value "180.5")))
    (is (= -3.0 (sut/parse-numeric-value " -3 ")))
    (is (nil? (sut/parse-numeric-value "12px")))
    (is (nil? (sut/parse-numeric-value "2026-09-01")))
    (is (nil? (sut/parse-numeric-value "")))
    (is (nil? (sut/parse-numeric-value nil)))
    (is (nil? (sut/parse-numeric-value js/NaN)))
    (is (nil? (sut/parse-numeric-value js/Infinity))))

  (testing "entry-numeric-value extracts normalized key value"
    (let [entry {:id "e1"
                 :timestamp "2026-09-01T10:00:00Z"
                 :data {:weight_lbs "180.5"
                        :mood "good"}}]
      (is (= 180.5 (sut/entry-numeric-value entry "weight-lbs")))
      (is (= 180.5 (sut/entry-numeric-value entry :weight-lbs)))
      (is (nil? (sut/entry-numeric-value entry "mood")))
      (is (nil? (sut/entry-numeric-value entry "missing")))))

  (testing "time-weighted-average computes trapezoidal average"
    (let [e1 {:id "e1" :timestamp "2026-09-01T00:00:00Z"
              :data {:hours 10}}
          e2 {:id "e2" :timestamp "2026-09-01T01:00:00Z"
              :data {:hours 10}}
          e3 {:id "e3" :timestamp "2026-09-01T05:00:00Z"
              :data {:hours 20}}
          bad {:id "e4" :timestamp "2026-09-01T06:00:00Z"
               :data {:hours "n/a"}}]
      (is (nil? (sut/time-weighted-average [e1] :hours)))
      (is (nil? (sut/time-weighted-average [e1 e1] :hours)))
      (is (= 14.0 (sut/time-weighted-average [e3 e1 bad e2] :hours)))))

  (testing "rate-of-change-per-second computes chronological slope"
    (let [e1 {:id "e1" :timestamp "2026-09-01T00:00:00Z"
              :data {:hours 10}}
          e2 {:id "e2" :timestamp "2026-09-01T02:00:00Z"
              :data {:hours 14}}]
      (is (nil? (sut/rate-of-change-per-second [e1] :hours)))
      (is (nil? (sut/rate-of-change-per-second [e1 e1] :hours)))
      (is (< (js/Math.abs (- (/ 4 7200)
                             (sut/rate-of-change-per-second [e2 e1] :hours)))
             1e-9))))

  (testing "formatting helpers for numbers, deltas, and rates"
    (is (= "180" (sut/format-number 180.0)))
    (is (= "180.5" (sut/format-number 180.5)))
    (is (= "180.26" (sut/format-number 180.256)))
    (is (= "0" (sut/format-number -0.0)))
    (is (= "+2.5" (sut/format-signed-delta 2.5)))
    (is (= "-1.2" (sut/format-signed-delta -1.2)))
    (is (= "0" (sut/format-signed-delta 0)))
    (is (= "-1.5/d" (sut/format-rate-of-change (/ -1.5 86400) 86400)))
    (is (= "+2/h" (sut/format-rate-of-change (/ 2 3600) 3600)))
    (is (= "+3/m" (sut/format-rate-of-change (/ 3 60) 60)))
    (is (= "-0.5/s" (sut/format-rate-of-change -0.5 10)))))

(deftest sparkline-points-test
  (testing "returns nil when fewer than 2 valid points"
    (is (nil? (sut/sparkline-points nil 240 44 4)))
    (is (nil? (sut/sparkline-points
               [{:timestamp "2026-09-01T00:00:00Z" :value 10}]
               240 44 4))))

  (testing "maps time-scaled x/y coordinates and min/max/latest"
    (let [res (sut/sparkline-points
               [{:timestamp "2026-09-01T00:00:00Z" :value 100}
                {:timestamp "2026-09-02T00:00:00Z" :value 150}
                {:timestamp "2026-09-03T00:00:00Z" :value 200}]
               240 44 4)]
      (is (= 100 (:min res)))
      (is (= 200 (:max res)))
      (is (= 200 (:latest res)))
      (is (= [4.0 120.0 236.0] (mapv :x (:points res))))
      (is (= [40.0 22.0 4.0] (mapv :y (:points res))))))

  (testing "centers y when all values are equal"
    (let [res (sut/sparkline-points
               [{:timestamp "2026-09-01T00:00:00Z" :value 42}
                {:timestamp "2026-09-02T00:00:00Z" :value 42}]
               240 44 4)]
      (is (= [22.0 22.0] (mapv :y (:points res)))))))

(deftest numeric-deltas-and-monotonic-test
  (testing "numeric-deltas computes consecutive differences"
    (is (= [] (sut/numeric-deltas [])))
    (is (= [] (sut/numeric-deltas [{:timestamp "2026-09-01T00:00:00Z" :value 10}])))
    (is (= [{:timestamp "2026-09-02T00:00:00Z" :value 5}
            {:timestamp "2026-09-03T00:00:00Z" :value -2}]
           (sut/numeric-deltas
            [{:timestamp "2026-09-01T00:00:00Z" :value 10}
             {:timestamp "2026-09-02T00:00:00Z" :value 15}
             {:timestamp "2026-09-03T00:00:00Z" :value 13}]))))

  (testing "monotonic-counter? requires 3+ points, deltas >= 0, and one > 0"
    (is (false? (sut/monotonic-counter?
                 [{:timestamp "2026-09-01T00:00:00Z" :value 10}
                  {:timestamp "2026-09-02T00:00:00Z" :value 20}])))
    (is (false? (sut/monotonic-counter?
                 [{:timestamp "2026-09-01T00:00:00Z" :value 10}
                  {:timestamp "2026-09-02T00:00:00Z" :value 10}
                  {:timestamp "2026-09-03T00:00:00Z" :value 10}])))
    (is (false? (sut/monotonic-counter?
                 [{:timestamp "2026-09-01T00:00:00Z" :value 10}
                  {:timestamp "2026-09-02T00:00:00Z" :value 15}
                  {:timestamp "2026-09-03T00:00:00Z" :value 13}])))
    (is (true? (sut/monotonic-counter?
                [{:timestamp "2026-09-01T00:00:00Z" :value 100}
                 {:timestamp "2026-09-02T00:00:00Z" :value 100}
                 {:timestamp "2026-09-03T00:00:00Z" :value 125}]))))

  (testing "sparkline-points computes zero-y when range crosses zero"
    (let [crossing (sut/sparkline-points
                    [{:timestamp "2026-09-01T00:00:00Z" :value -10}
                     {:timestamp "2026-09-02T00:00:00Z" :value 10}]
                    240 44 4)
          positive (sut/sparkline-points
                    [{:timestamp "2026-09-01T00:00:00Z" :value 10}
                     {:timestamp "2026-09-02T00:00:00Z" :value 20}]
                    240 44 4)]
      (is (= 22.0 (:zero-y crossing)))
      (is (nil? (:zero-y positive))))))

(deftest filter-entries-by-query-test
  (let [entries [{:id "1"
                  :timestamp "2026-09-01T08:00:00Z"
                  :description "Morning Run"
                  :data {:miles 3.5 :mood "energetic"}}
                 {:id "2"
                  :timestamp "2026-09-02T12:30:00Z"
                  :description "Lunch"
                  :data {:food "oatmeal"}}]]
    (testing "blank or nil query returns all entries"
      (is (= entries (sut/filter-entries-by-query entries nil)))
      (is (= entries (sut/filter-entries-by-query entries "")))
      (is (= entries (sut/filter-entries-by-query entries "   "))))
    (testing "case-insensitive match on description, timestamp, key, value"
      (is (= ["1"]
             (mapv :id (sut/filter-entries-by-query entries "morning"))))
      (is (= ["2"]
             (mapv :id (sut/filter-entries-by-query entries "2026-09-02"))))
      (is (= ["1"]
             (mapv :id (sut/filter-entries-by-query entries "MILES"))))
      (is (= ["2"]
             (mapv :id (sut/filter-entries-by-query entries "OATMEAL")))))
    (testing "non-matching query returns empty vector"
      (is (= [] (sut/filter-entries-by-query entries "zzzzz"))))))

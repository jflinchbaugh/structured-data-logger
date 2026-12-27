(ns structured-data-logger.db-test
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.java.io :as io]
            [datahike.api :as d]
            [structured-data-logger.db :as db]))

(deftest datahike-storage-test
  (testing "db operations persist journals and entries in Datahike"
    (let [tmp-dir (str "/tmp/datahike-test-" (java.util.UUID/randomUUID))]
      (try
        (db/connect! tmp-dir)
        (is (= {} (db/all-journals)))
        (db/register-journal! "user-dh" "dh@example.com" "password123")
        (is (db/journal-exists? "user-dh"))
        ;; Add a journal entry with structured data
        (let [sample-entry {:id "e-test-1"
                            :timestamp "2026-10-31T12:00:00Z"
                            :description "Medication"
                            :data {:pills 2 :med "aspirin"}}]
          (db/record-transactions! "user-dh" [{:op "put" :entry sample-entry}])
          (is (= {:journals 1 :entries 1 :transactions 1}
                 (db/storage-summary)))
          ;; Disconnect and reconnect to verify persistence and structured EAV
          (db/disconnect!)
          (is (.exists (java.io.File. tmp-dir)))
          (db/connect! tmp-dir)
          (is (db/journal-exists? "user-dh"))
          (let [j (db/get-journal "user-dh")]
            (is (= "dh@example.com" (:login j)))
            (is (= 2 (:schema-version j)))
            (is (= [sample-entry] (:entries j))))
          ;; Query Datahike natively via Datalog using structured attributes
          (let [conn @db/conn
                query-result (d/q '[:find ?desc ?pills ?med
                                    :where
                                    [?j :journal/id "user-dh"]
                                    [?j :journal/entries ?e]
                                    [?e :entry/description ?desc]
                                    [?e :entry.data/pills ?pills]
                                    [?e :entry.data/med ?med]]
                                  @conn)]
            (is (= #{["Medication" 2 "aspirin"]} query-result))))
        (db/unregister-journal! "user-dh")
        (is (not (db/journal-exists? "user-dh")))
        (db/disconnect!)
        (db/connect! tmp-dir)
        (is (not (db/journal-exists? "user-dh")))
        (finally
          (db/disconnect!)
          (doseq [suffix ["" "-wal" "-shm" "-journal"]]
            (try
              (io/delete-file (java.io.File. (str tmp-dir suffix)) true)
              (catch Exception _ nil))))))))

(deftest dump-and-load-test
  (testing "dump-db and load-db roundtrip journals"
    (let [dh-dir-1 (str "/tmp/dh-dump-1-" (java.util.UUID/randomUUID))
          dh-dir-2 (str "/tmp/dh-dump-2-" (java.util.UUID/randomUUID))
          backup-file (java.io.File/createTempFile "journal-dump" ".edn")]
      (try
        ;; Setup data in DB 1
        (db/connect! dh-dir-1)
        (db/register-journal! "user-dump" "dump@example.com" "pw123")
        (db/dump-db! (.getAbsolutePath backup-file))
        (db/disconnect!)

        ;; Load data into DB 2
        (db/connect! dh-dir-2)
        (is (= {} (db/all-journals)))
        (db/load-db! (.getAbsolutePath backup-file))
        (is (db/journal-exists? "user-dump"))
        (is (= "dump@example.com" (:login (db/get-journal "user-dump"))))

        (db/disconnect!)
        ;; Verify persistence in DB 2
        (db/connect! dh-dir-2)
        (is (db/journal-exists? "user-dump"))
        (finally
          (db/disconnect!)
          (when (.exists backup-file) (.delete backup-file))
          (doseq [d [dh-dir-1 dh-dir-2]
                  suffix ["" "-wal" "-shm" "-journal"]]
            (try
              (io/delete-file (java.io.File. (str d suffix)) true)
              (catch Exception _ nil))))))))

(deftest datahike-config-test
  (testing "datahike-config handles nil, blank, and :memory paths with sqlite"
    (is (= :memory (get-in (db/datahike-config ":memory") [:store :backend])))
    (is (= :jdbc (get-in (db/datahike-config nil) [:store :backend])))
    (is (= "sqlite" (get-in (db/datahike-config nil) [:store :dbtype])))
    (is (= "/var/lib/datahike/journal.sqlite"
           (get-in (db/datahike-config nil) [:store :dbname])))
    (is (= "/var/lib/datahike/journal.sqlite"
           (get-in (db/datahike-config "") [:store :dbname])))
    (is (= "/custom/path"
           (get-in (db/datahike-config "/custom/path") [:store :dbname])))))

(deftest gc-and-vacuum-test
  (testing "gc! and vacuum! are safe no-ops on :memory backend"
    (try
      (db/connect! ":memory")
      (is (nil? (db/gc!)))
      (is (nil? (db/vacuum!)))
      (finally
        (db/disconnect!))))
  (testing "gc-and-vacuum! runs on sqlite without error and preserves data"
    (let [tmp-db (str "/tmp/dh-gc-test-" (java.util.UUID/randomUUID))]
      (try
        (db/connect! tmp-db)
        (db/register-journal! "user-gc" "gc@example.com" "pw123")
        (db/record-transactions!
         "user-gc"
         [{:op "put"
           :entry {:id "e-gc-1"
                   :timestamp "2026-10-31T12:00:00Z"
                   :description "To keep"}}
          {:op "put"
           :entry {:id "e-gc-2"
                   :timestamp "2026-10-31T12:01:00Z"
                   :description "Second entry"}}])
        (db/gc-and-vacuum!)
        (is (db/journal-exists? "user-gc"))
        (is (= ["e-gc-1" "e-gc-2"]
               (mapv :id (:entries (db/get-journal "user-gc")))))
        (db/disconnect!)
        (db/connect! tmp-db)
        (is (db/journal-exists? "user-gc"))
        (is (= ["e-gc-1" "e-gc-2"]
               (mapv :id (:entries (db/get-journal "user-gc")))))
        (db/record-transactions!
         "user-gc"
         [{:op "put"
           :entry {:id "e-gc-3"
                   :timestamp "2026-10-31T12:02:00Z"
                   :description "After GC"}}])
        (is (= ["e-gc-1" "e-gc-2" "e-gc-3"]
               (mapv :id (:entries (db/get-journal "user-gc")))))
        (finally
          (db/disconnect!)
          (doseq [suffix ["" "-wal" "-shm" "-journal"]]
            (try
              (io/delete-file (java.io.File. (str tmp-db suffix)) true)
              (catch Exception _ nil))))))))

(deftest record-transactions-noop-and-batch-test
  (testing "batch put/update/delete and no-op sync skipping d/transact"
    (try
      (db/connect! ":memory")
      (db/register-journal! "user-opt" "opt@example.com" "pw123")
      (let [e1 {:id "e-1"
                :timestamp "2026-10-31T10:00:00Z"
                :description "First"}
            e2 {:id "e-2"
                :timestamp "2026-10-31T11:00:00Z"
                :description "Second"}
            e1-updated {:id "e-1"
                        :timestamp "2026-10-31T10:00:00Z"
                        :description "First updated"}
            res (db/record-transactions!
                 "user-opt"
                 [{:client-tx-id "tx-1" :op "put" :entry e1}
                  {:client-tx-id "tx-2" :op "put" :entry e2}
                  {:client-tx-id "tx-3" :op "put" :entry e1-updated}
                  {:client-tx-id "tx-4" :op "delete" :id "e-2"}])]
        (is (= 4 (:last-tx-id res)))
        (is (= [e1-updated] (:entries (db/get-journal "user-opt")))))
      (let [transact-calls (atom 0)
            orig-transact d/transact]
        (with-redefs [d/transact (fn [& args]
                                   (swap! transact-calls inc)
                                   (apply orig-transact args))]
          (let [empty-res (db/record-transactions! "user-opt" [])
                dup-res (db/record-transactions!
                         "user-opt"
                         [{:client-tx-id "tx-1"
                           :op "put"
                           :entry {:id "e-1"
                                   :timestamp "2026-10-31T10:00:00Z"
                                   :description "Dup"}}])]
            (is (= 0 @transact-calls))
            (is (= 4 (:last-tx-id empty-res)))
            (is (= 4 (:last-tx-id dup-res)))
            (is (nil? (:entries dup-res)))
            (is (= 4 (count (:tx-log dup-res)))))))
      (finally
        (db/disconnect!)))))

(deftest record-transactions-incremental-test
  (testing "only transacts changed/deleted entries and handles attr removal"
    (try
      (db/connect! ":memory")
      (db/register-journal! "user-inc" "inc@example.com" "pw123")
      (db/record-transactions!
       "user-inc"
       [{:client-tx-id "tx-1"
         :op "put"
         :entry {:id "e-1"
                 :timestamp "2026-10-31T10:00:00Z"
                 :description "First"
                 :data {:a 1 :b 2}}}
        {:client-tx-id "tx-2"
         :op "put"
         :entry {:id "e-2"
                 :timestamp "2026-10-31T11:00:00Z"
                 :description "Second"
                 :data {:c 3}}}])
      (let [captured (atom nil)
            orig-transact d/transact]
        (with-redefs [d/transact (fn [conn tx-data]
                                   (reset! captured tx-data)
                                   (orig-transact conn tx-data))]
          (db/record-transactions!
           "user-inc"
           [{:client-tx-id "tx-3"
             :op "put"
             :entry {:id "e-3"
                     :timestamp "2026-10-31T12:00:00Z"
                     :description "Third"}}]))
        (let [journal-tx (first @captured)]
          (is (= 1 (count (:journal/entries journal-tx))))))
      (db/record-transactions!
       "user-inc"
       [{:client-tx-id "tx-4"
         :op "put"
         :entry {:id "e-1"
                 :timestamp "2026-10-31T10:00:00Z"
                 :description "First"
                 :data {:a 10}}}])
      (let [entries (:entries (db/get-journal "user-inc"))
            e1 (first (filter (fn [e] (= "e-1" (:id e))) entries))]
        (is (= {:a 10} (:data e1))))
      (db/record-transactions!
       "user-inc"
       [{:client-tx-id "tx-5" :op "delete" :id "e-2"}])
      (is (= ["e-1" "e-3"]
             (mapv :id (:entries (db/get-journal "user-inc")))))
      (finally
        (db/disconnect!)))))

(deftest recount-test
  (testing "recount! runs on an active connection and preserves data"
    (try
      (db/connect! ":memory")
      (db/register-journal! "user-rc" "rc@example.com" "pw123")
      (db/record-transactions!
       "user-rc"
       [{:client-tx-id "tx-rc-1"
         :op "put"
         :entry {:id "e-rc-1"
                 :timestamp "2026-10-31T12:00:00Z"
                 :description "Recount test"}}])
      (let [census (db/recount!)]
        (is (map? census))
        (is (= ["e-rc-1"]
               (mapv :id (:entries (db/get-journal "user-rc"))))))
      (finally
        (db/disconnect!)))))

(deftest record-transactions-incremental-test
  (testing "only transacts changed/deleted entries and handles attr removal"
    (try
      (db/connect! ":memory")
      (db/register-journal! "user-inc" "inc@example.com" "pw123")
      (db/record-transactions!
       "user-inc"
       [{:client-tx-id "tx-1"
         :op "put"
         :entry {:id "e-1"
                 :timestamp "2026-10-31T10:00:00Z"
                 :description "First"
                 :data {:a 1 :b 2}}}
        {:client-tx-id "tx-2"
         :op "put"
         :entry {:id "e-2"
                 :timestamp "2026-10-31T11:00:00Z"
                 :description "Second"
                 :data {:c 3}}}])
      (let [captured (atom nil)
            orig-transact d/transact]
        (with-redefs [d/transact (fn [conn tx-data]
                                   (reset! captured tx-data)
                                   (orig-transact conn tx-data))]
          (db/record-transactions!
           "user-inc"
           [{:client-tx-id "tx-3"
             :op "put"
             :entry {:id "e-3"
                     :timestamp "2026-10-31T12:00:00Z"
                     :description "Third"}}]))
        (let [journal-tx (first @captured)]
          (is (= 1 (count (:journal/entries journal-tx))))))
      (db/record-transactions!
       "user-inc"
       [{:client-tx-id "tx-4"
         :op "put"
         :entry {:id "e-1"
                 :timestamp "2026-10-31T10:00:00Z"
                 :description "First"
                 :data {:a 10}}}])
      (let [entries (:entries (db/get-journal "user-inc"))
            e1 (first (filter (fn [e] (= "e-1" (:id e))) entries))]
        (is (= {:a 10} (:data e1))))
      (db/record-transactions!
       "user-inc"
       [{:client-tx-id "tx-5" :op "delete" :id "e-2"}])
      (is (= ["e-1" "e-3"]
             (mapv :id (:entries (db/get-journal "user-inc")))))
      (finally
        (db/disconnect!)))))

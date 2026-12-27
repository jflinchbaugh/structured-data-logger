(ns structured-data-logger.db
  (:require [datahike.api :as d]
            [datahike.index.recount :as recount]
            [konserve-jdbc.core]
            [buddy.hashers :as hashers]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [taoensso.telemere :as tel]
            [tick.core :as t]))

(def ^:const current-schema-version 2)
(def ^:const datahike-store-id #uuid "550e8400-e29b-41d4-a716-446655440001")

(defonce conn (atom nil))

(defn datahike-config
  [path]
  (if (= path ":memory")
    {:store {:backend :memory
             :id datahike-store-id}
     :schema-flexibility :read
     :value-caps :default
     :keep-history? false}
    {:store {:backend :jdbc
             :dbtype "sqlite"
             :dbname (if (str/blank? path)
                       "/var/lib/datahike/journal.sqlite"
                       path)
             :id datahike-store-id}
     :schema-flexibility :read
     :value-caps :default
     :keep-history? false}))

(defn valid-entry?
  "Returns true if e is a valid entry map with non-blank id and timestamp."
  [e]
  (boolean
   (and (map? e)
        (string? (:id e))
        (not (str/blank? (:id e)))
        (string? (:timestamp e))
        (not (str/blank? (:timestamp e))))))

(defn valid-op?
  [op]
  (and (map? op)
       (let [t (name (or (:op op) "put"))]
         (case t
           "put" (valid-entry? (:entry op))
           "delete" (let [tid (or (:id op) (get-in op [:entry :id]))]
                      (and (string? tid) (not (str/blank? tid))))
           false))))

(defn entry->datahike-entity
  [entry]
  (let [base {:entry/id (:id entry)
              :entry/timestamp (:timestamp entry)
              :entry/description (or (:description entry) "")}
        data-eav (reduce-kv (fn [m k v]
                              (let [attr (keyword "entry.data" (name k))]
                                (assoc m attr v)))
                            {}
                            (:data entry))]
    (merge base data-eav)))

(defn datahike-entity->entry
  [entity]
  (let [base {:id (:entry/id entity)
              :timestamp (:entry/timestamp entity)
              :description (:entry/description entity)}
        data-map (reduce-kv (fn [m k v]
                              (if (= "entry.data" (namespace k))
                                (assoc m (keyword (name k)) v)
                                m))
                            {}
                            entity)]
    (if (seq data-map)
      (assoc base :data data-map)
      base)))

(defn init-schema!
  [connection]
  (d/transact connection
              [{:db/ident :journal/id
                :db/valueType :db.type/string
                :db/cardinality :db.cardinality/one
                :db/unique :db.unique/identity}
               {:db/ident :journal/entries
                :db/valueType :db.type/ref
                :db/cardinality :db.cardinality/many
                :db/isComponent true}
               {:db/ident :entry/id
                :db/valueType :db.type/string
                :db/cardinality :db.cardinality/one
                :db/unique :db.unique/identity}]))

(defn disconnect!
  []
  (when-let [c @conn]
    (try
      (d/release c)
      (catch Exception _ nil))
    (reset! conn nil)))

(defn connect!
  ([]
   (connect! nil))
  ([path]
   (disconnect!)
   (let [cfg (datahike-config path)]
     (when-not (d/database-exists? cfg)
       (d/create-database cfg))
     (let [c (d/connect cfg)]
       (reset! conn c)
       (init-schema! c)
       c))))

(def sqlite-params
  (str "journal_mode=WAL&synchronous=NORMAL&"
       "journal_size_limit=67108864&busy_timeout=5000"))

(defn sqlite-jdbc-url [dbname]
  (str "jdbc:sqlite:" dbname "?" sqlite-params))

(defn gc!
  ([]
   (gc! @conn))
  ([connection]
   (when (and connection
              (not= :memory
                    (get-in (d/db connection) [:config :store :backend])))
     @(d/gc-storage connection (java.util.Date.) {:min-age-ms 0})
     nil)))

(defn vacuum!
  ([]
   (when-let [c @conn]
     (vacuum! (get-in (d/db c) [:config]))))
  ([config]
   (when (= "sqlite" (get-in config [:store :dbtype]))
     (when-let [dbname (get-in config [:store :dbname])]
       (when (.exists (io/file dbname))
         (try
           (with-open [c (java.sql.DriverManager/getConnection
                          (sqlite-jdbc-url dbname))
                       stmt (.createStatement c)]
             (.execute stmt "VACUUM;")
             (.execute stmt "PRAGMA wal_checkpoint(TRUNCATE);")
             nil)
           (catch Throwable t
             (tel/log!
              {:level :error
               :data {:msg "Failed to vacuum SQLite database"
                      :dbname dbname}
               :error t})
             nil)))))))

(defn gc-and-vacuum!
  []
  (gc!)
  (vacuum!))

(defn recount!
  "Recounts Datahike index branch counts on the connection (#1108)."
  ([]
   (recount! @conn))
  ([connection]
   (when connection
     (let [census (recount/recount! connection)]
       (tel/log! {:level :info
                  :data {:msg "Recounted Datahike index counts"
                         :census census}})
       census))))

(defn journal-exists?
  [id]
  (when-let [c @conn]
    (boolean (d/q '[:find ?e .
                    :in $ ?jid
                    :where [?e :journal/id ?jid]]
                  @c id))))

(defn get-journal-auth
  "Returns [login password-hash] for journal id, or nil."
  [id]
  (when-let [c @conn]
    (d/q '[:find [?login ?pw]
           :in $ ?jid
           :where [?e :journal/id ?jid]
           [?e :journal/login ?login]
           [?e :journal/password ?pw]]
         @c id)))

(defn register-journal!
  [id login password]
  (when-let [c @conn]
    (d/transact c [{:journal/id id
                    :journal/login login
                    :journal/password (hashers/derive password)
                    :journal/schema-version current-schema-version
                    :journal/last-tx-id 0
                    :journal/tx-log (pr-str [])
                    :journal/entries []}])
    (tel/log! :info (format "Registered '%s' for '%s'" id login))
    true))

(defn unregister-journal!
  [id]
  (when-let [c @conn]
    (d/transact c [[:db.fn/retractEntity [:journal/id id]]])
    (tel/log! :info (format "Unregistered '%s'" id))
    true))

(defn owner?
  [id login]
  (when-let [c @conn]
    (let [stored-login (d/q '[:find ?login .
                              :in $ ?jid
                              :where [?e :journal/id ?jid]
                              [?e :journal/login ?login]]
                            @c id)]
      (= stored-login login))))

(defn get-journal-download
  "Returns {:entries [...] :last-tx-id n} for download handler."
  [id]
  (when-let [c @conn]
    (let [entity (d/pull @c
                         '[:journal/last-tx-id
                           {:journal/entries [*]}]
                         [:journal/id id])
          entries (mapv datahike-entity->entry
                        (or (:journal/entries entity) []))
          sorted-entries (vec (sort-by :timestamp entries))]
      {:entries sorted-entries
       :last-tx-id (or (:journal/last-tx-id entity) 0)})))

(defn get-journal
  "Returns full in-memory-like representation of a journal for id."
  [id]
  (when-let [c @conn]
    (let [entity (d/pull @c
                         '[:journal/id
                           :journal/login
                           :journal/password
                           :journal/schema-version
                           :journal/last-tx-id
                           :journal/tx-log
                           {:journal/entries [*]}]
                         [:journal/id id])]
      (when (:journal/id entity)
        (let [entries (mapv datahike-entity->entry
                            (or (:journal/entries entity) []))
              tx-log-raw (:journal/tx-log entity)
              tx-log (when tx-log-raw
                       (try
                         (edn/read-string tx-log-raw)
                         (catch Exception _ [])))]
          {:login (:journal/login entity)
           :password (:journal/password entity)
           :schema-version (or (:journal/schema-version entity)
                               current-schema-version)
           :last-tx-id (or (:journal/last-tx-id entity) 0)
           :tx-log (or tx-log [])
           :entries (vec (sort-by :timestamp
                                  (filterv valid-entry? entries)))})))))

(defn- net-ops-by-entry-id
  [ops]
  (reduce (fn [acc op]
            (let [op-type (name (or (:op op) "put"))
                  eid (if (= "delete" op-type)
                        (or (:id op) (get-in op [:entry :id]))
                        (get-in op [:entry :id]))]
              (if (and (string? eid) (not (str/blank? eid)))
                (assoc acc eid op)
                acc)))
          {}
          ops))

(defn- build-incremental-tx-data
  [db journal-id new-last-tx-id updated-log ops]
  (let [net-ops (net-ops-by-entry-id ops)
        {:keys [put-entities retractions]}
        (reduce-kv
         (fn [{:keys [put-entities retractions]} eid op]
           (let [op-type (name (or (:op op) "put"))]
             (case op-type
               "delete"
               (if (d/q '[:find ?e .
                          :in $ ?eid
                          :where [?e :entry/id ?eid]]
                        db eid)
                 {:put-entities put-entities
                  :retractions (conj retractions
                                     [:db.fn/retractEntity [:entry/id eid]])}
                 {:put-entities put-entities
                  :retractions retractions})

               "put"
               (let [new-entity (entry->datahike-entity (:entry op))
                     existing (when (d/q '[:find ?e .
                                           :in $ ?eid
                                           :where [?e :entry/id ?eid]]
                                         db eid)
                                (d/pull db '[*] [:entry/id eid]))
                     attr-retractions
                     (if (:db/id existing)
                       (reduce-kv
                        (fn [acc k v]
                          (if (and (= "entry.data" (namespace k))
                                   (not (contains? new-entity k)))
                            (conj acc [:db/retract [:entry/id eid] k v])
                            acc))
                        []
                        existing)
                       [])]
                 {:put-entities (conj put-entities new-entity)
                  :retractions (into retractions attr-retractions)})

               {:put-entities put-entities
                :retractions retractions})))
         {:put-entities [] :retractions []}
         net-ops)
        journal-tx (cond-> {:journal/id journal-id
                            :journal/last-tx-id new-last-tx-id
                            :journal/tx-log (pr-str updated-log)}
                     (seq put-entities)
                     (assoc :journal/entries put-entities))]
    (into [journal-tx] retractions)))

(defn record-transactions!
  "Records new sync operations for journal-id and updates entries/tx-log."
  [journal-id new-ops]
  (when-let [c @conn]
    (let [entity (d/pull @c
                         '[:journal/last-tx-id
                           :journal/tx-log]
                         [:journal/id journal-id])
          tx-log-raw (:journal/tx-log entity)
          tx-log (if tx-log-raw
                   (try
                     (edn/read-string tx-log-raw)
                     (catch Exception _ []))
                   [])
          existing-client-txs (into #{} (keep :client-tx-id tx-log))
          unseen-ops (->> (or new-ops [])
                          (filter valid-op?)
                          (remove (fn [op]
                                    (and (:client-tx-id op)
                                         (existing-client-txs
                                          (:client-tx-id op)))))
                          vec)
          start-tx-id (or (:journal/last-tx-id entity) 0)]
      (if (empty? unseen-ops)
        {:last-tx-id start-tx-id
         :tx-log tx-log}
        (let [now-str (str (t/instant))
              indexed-txs (map-indexed
                           (fn [idx op]
                             (let [tid (+ start-tx-id (inc idx))
                                   op-type (name (or (:op op) "put"))]
                               (merge op
                                      {:tx-id tid
                                       :tx-time now-str
                                       :op op-type})))
                           unseen-ops)
              new-last-tx-id (+ start-tx-id (count unseen-ops))
              updated-log (into tx-log indexed-txs)
              tx-data (build-incremental-tx-data
                       @c journal-id new-last-tx-id updated-log indexed-txs)]
          (d/transact c tx-data)
          {:last-tx-id new-last-tx-id
           :tx-log updated-log})))))

(defn storage-summary
  "Returns a summary map of current database state: journal count,
   entry count, and transaction count."
  []
  (if-let [c @conn]
    (let [db @c
          j-count (count (d/q '[:find ?j :where [?j :journal/id]] db))
          entries-count (count (d/q '[:find ?e :where [?e :entry/id]] db))
          tx-counts (d/q '[:find ?j ?tx
                           :where [?j :journal/id]
                           [?j :journal/last-tx-id ?tx]]
                         db)
          tx-total (reduce + 0 (map second tx-counts))]
      {:journals j-count
       :entries entries-count
       :transactions tx-total})
    {:journals 0 :entries 0 :transactions 0}))

(defn all-journals
  "Returns a map of {id journal-data} for all journals in database."
  []
  (if-let [c @conn]
    (let [db @c
          jids (d/q '[:find [?id ...] :where [?e :journal/id ?id]] db)]
      (into {} (map (fn [id] [id (get-journal id)]) jids)))
    {}))

(defn dump-db!
  "Dump all journal data currently in database to an EDN file or OutputStream.
   Defaults to stdout if no target is provided."
  ([]
   (dump-db! *out*))
  ([target]
   (let [content (pr-str (all-journals))]
     (if (string? target)
       (spit target content)
       (binding [*out* target]
         (println content))))))

(defn load-db!
  "Load journal data from an EDN file, string, or InputStream into database."
  [source]
  (let [raw (if (string? source)
              (let [f (java.io.File. source)]
                (if (.exists f)
                  (slurp f)
                  source))
              (slurp source))
        parsed (edn/read-string raw)]
    (when (map? parsed)
      (doseq [[jid data] parsed]
        (let [entries (filterv valid-entry? (or (:entries data) []))]
          (when-let [c @conn]
            (d/transact c
                        [{:journal/id jid
                          :journal/login (:login data)
                          :journal/password (:password data)
                          :journal/schema-version (or (:schema-version data)
                                                      current-schema-version)
                          :journal/last-tx-id (or (:last-tx-id data) 0)
                          :journal/tx-log (pr-str (or (:tx-log data) []))
                          :journal/entries (mapv entry->datahike-entity
                                                 entries)}])))))))

(comment

  (let [db (d/db @conn)
        results (d/q '[:find ?e :where [?e :journal/id]] db)
        loaded-1 (map (fn [[id]]
                        (d/pull db '[:journal/id {:journal/entries [*]}] id))
                      results)
        loaded-2 (map (fn [[id]]
                        (d/pull db '[:journal/id :journal/entries] id))
                      results)]
    [loaded-1 loaded-2])

  (storage-summary)

  (d/q '[:find ?jid ?date ?range
         :where
         [?j :journal/id ?jid]
         [?j :journal/entries ?e]
         [?e :entry.data/bolt-range ?range]
         [?e :entry/timestamp ?date]
         [?e :entry/id ?eid]]
       @@conn)


  (d/pull @@conn
          '[:journal/id
            :journal/login
            :journal/last-tx-id
            {:journal/entries [:entry.data/weight]}]
          [:journal/id "john"])


  .)

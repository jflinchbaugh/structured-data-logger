(ns structured-data-logger.ui
  (:require [helix.core :refer [defnc $]]
            [helix.hooks :as hooks]
            [helix.dom :as d]
            [clojure.string :as str]
            [cljs-http.client :as http]
            [cljs.core.async :refer [go <!]]
            [structured-data-logger.core :as core]
            [structured-data-logger.localstorage :as ls]
            [structured-data-logger.version :as version]
            [structured-data-logger.entry-form :as entry-form]
            [structured-data-logger.entries-view :as entries-view]
            [structured-data-logger.dashboard :as dashboard]))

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

(def theme-colors
  {:light "#f8fafc"
   :dark "#0f172a"})

(defn apply-theme!
  "Applies the resolved theme ('light' or 'dark') to documentElement
   and updates any meta[name=theme-color] tags."
  ([theme]
   (apply-theme! theme (system-prefers-dark?)))
  ([theme prefers-dark?]
   (when (and (exists? js/document) (.-documentElement js/document))
     (let [resolved (core/resolve-theme theme prefers-dark?)
           color (get theme-colors resolved)]
       (.setAttribute (.-documentElement js/document)
                      "data-theme"
                      (name resolved))
       (doseq [meta-el (array-seq
                        (.querySelectorAll js/document
                                           "meta[name=\"theme-color\"]"))]
         (.setAttribute meta-el "content" color))))))

(defnc settings-view
  [{:keys [config
           pending-ops
           default-tab
           on-change-default-tab
           on-save-config
           on-register
           on-sync
           on-open-dashboard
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

     (d/div
      {:class "settings-section"}
      (d/h4 {:class "settings-section-title"} "Tools")
      (d/a
       {:class "btn btn-secondary"
        :href "#dashboard"
        :on-click (fn []
                    (when on-open-dashboard
                      (on-open-dashboard)))}
       "Open Analytics Dashboard"))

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
        [storage-error set-storage-error] (hooks/use-state nil)
        [theme set-theme]
        (hooks/use-state (fn [] (core/normalize-theme (ls/get-item :theme))))
        syncing-ref (hooks/use-ref false)
        state-ref (hooks/use-ref nil)]

    (set! (.-current state-ref)
          {:entries entries
           :pending-ops pending-ops
           :last-tx-id last-tx-id
           :config config})

    (let [persist-item!
          (fn [k v]
            (let [res (ls/set-item! k v)]
              (if (false? (:ok res))
                (set-storage-error
                 (str "Unable to save locally (storage may be full): "
                      (:error res)))
                (when (= k :journal-entries)
                  (set-storage-error nil)))
              res))

          save-local!
          (fn [new-entries new-ops]
            (let [clean-entries (filterv core/valid-entry? (or new-entries []))]
              (set-entries clean-entries)
              (persist-item! :journal-entries clean-entries)
              (when new-ops
                (set-pending-ops new-ops)
                (persist-item! :pending-ops new-ops))))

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
                              (persist-item! :journal-entries clean)
                              (persist-item! :pending-ops
                                             (:pending-ops reconciled))
                              (persist-item! :last-tx-id server-last-tx)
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

          apply-sync-config!
          (fn [new-cfg & [{:keys [pending-ops status-msg]}]]
            (set-config new-cfg)
            (ls/set-item! :sync-config new-cfg)
            (when (some? pending-ops)
              (set-pending-ops pending-ops)
              (ls/set-item! :pending-ops pending-ops))
            (set-last-tx-id 0)
            (ls/set-item! :last-tx-id 0)
            (when (.-current state-ref)
              (set! (.-current state-ref)
                    (cond-> (assoc (.-current state-ref)
                                   :config new-cfg
                                   :last-tx-id 0)
                      (some? pending-ops) (assoc :pending-ops pending-ops))))
            (when status-msg
              (set-sync-status status-msg))
            (js/setTimeout
             (fn [] (do-sync! "Syncing full history..." 0))
             50))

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
                        (apply-sync-config!
                         {:user-id user-id
                          :username username
                          :password password}
                         {:status-msg (str "Registered: " (:body resp))})
                        (set-sync-status (str "Registration failed: "
                                              (:body resp)))))
                    (catch :default e
                      (set-sync-status (str "Registration error: "
                                            (.-message e)))))))))

          navigate-to!
          (fn [tab]
            (set-active-tab tab)
            (set-window-hash! tab))

          edit-entry!
          (fn [entry]
            (set-editing-entry entry)
            (set-initial-new-key nil)
            (navigate-to! :new))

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
                          (when (= active-tab :settings) " active"))
              :href "#settings"
              :on-click #(navigate-to! :settings)}
             "Sync / Settings"))

       (when storage-error
         (d/div
          {:class "storage-error-banner" :role "alert"}
          (d/span storage-error)
          (d/button
           {:type "button"
            :class "btn btn-secondary btn-small"
            :on-click (fn [] (set-storage-error nil))}
           "Dismiss")))

       (case active-tab
         :entries
         ($ entries-view/entries-list-view
            {:entries entries
             :on-edit edit-entry!
             :on-delete delete-entry!})

         :keys
         ($ entries-view/entries-by-key-view
            {:entries entries
             :initial-expanded-key expanded-key-on-return
             :on-edit edit-entry!
             :on-add-for-key (fn [k]
                               (set-editing-entry nil)
                               (set-expanded-key-on-return nil)
                               (set-initial-new-key k)
                               (navigate-to! :new))
             :on-delete delete-entry!})

         :new
         ($ entry-form/entry-form
            {:initial-entry editing-entry
             :initial-key initial-new-key
             :all-entries entries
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
                 (js/setTimeout do-sync! 50)))})

         :dashboard
         ($ dashboard/dashboard-view {:entries entries})

         :settings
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
                 (apply-sync-config!
                  new-cfg
                  {:pending-ops queued-ops
                   :status-msg "Settings saved. Syncing full history..."})))
             :on-register do-register!
             :on-sync do-sync!
             :on-open-dashboard (fn [] (navigate-to! :dashboard))})

         nil)))))

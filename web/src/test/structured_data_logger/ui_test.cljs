(ns structured-data-logger.ui-test
  (:require [cljs.test :refer [deftest is testing]]
            [helix.core :refer [$]]
            [structured-data-logger.test-support]
            [structured-data-logger.ui :as ui]
            [structured-data-logger.localstorage :as ls]))

(deftest window-tab-hash-test
  (testing "current-window-tab defaults to :entries when window has no hash"
    (when (exists? js/window)
      (set! (.-hash (.-location js/window)) ""))
    (is (= :entries (ui/current-window-tab))))
  (testing "window hash synchronization with mock window"
    (let [orig-window js/window
          fake-location #js {:hash "#dashboard"}
          fake-window #js {:location fake-location}]
      (js/goog.object.set js/goog.global "window" fake-window)
      (try
        (is (= :dashboard (ui/current-window-tab)))
        (ui/set-window-hash! :settings)
        (is (= "#settings" (.-hash fake-location)))
        (ui/set-window-hash! :entries)
        (is (= "#entries" (.-hash fake-location)))
        (finally
          (js/goog.object.set js/goog.global "window" orig-window))))))

(deftest app-root-entries-count-test
  (testing "AppRoot displays entries count in the Entries nav tab button"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          view (render ($ ui/app-root))]
      (try
        (is (some? (.getByText screen "Entries (0)")))
        (finally
          ((js/goog.object.get view "unmount")))))))

(deftest app-root-keys-flow-test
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
            (set! (.-hash (.-location js/window)) ""))
          (when (exists? js/localStorage)
            (.clear js/localStorage))))))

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

  (testing "apply-theme! updates meta theme-color"
    (let [meta-el (.createElement js/document "meta")]
      (.setAttribute meta-el "name" "theme-color")
      (.setAttribute meta-el "content" "#2563eb")
      (.appendChild (.-head js/document) meta-el)
      (try
        (ui/apply-theme! :auto true)
        (is (= "#0f172a" (.getAttribute meta-el "content")))
        (ui/apply-theme! :auto false)
        (is (= "#f8fafc" (.getAttribute meta-el "content")))
        (ui/apply-theme! :dark false)
        (is (= "#0f172a" (.getAttribute meta-el "content")))
        (ui/apply-theme! :light true)
        (is (= "#f8fafc" (.getAttribute meta-el "content")))
        (finally
          (.remove meta-el)))))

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
          ((js/goog.object.get view "unmount")))))))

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
          (let [settings-tab (.getByRole screen "link"
                                         #js {:name "Sync / Settings"})]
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
              (.clear js/localStorage))))))))

(deftest localstorage-error-banner-test
  (testing "ls/set-item! returns {:ok true} or {:ok false :error ...}"
    (is (= {:ok true} (ls/set-item! :test-ok {:a 1})))
    (.removeItem js/localStorage ":test-ok")
    (let [proto (js/Object.getPrototypeOf js/localStorage)
          orig-set-item (.-setItem proto)]
      (try
        (set! (.-setItem proto)
              (fn [_ _] (throw (js/Error. "QuotaExceededError"))))
        (is (= {:ok false :error "QuotaExceededError"}
               (ls/set-item! :test-fail {:a 1})))
        (finally
          (set! (.-setItem proto) orig-set-item)))))

  (testing "app-root shows dismissible alert when localStorage write fails"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)]
      (with-redefs [ls/set-item! (fn [_ _]
                                   {:ok false :error "QuotaExceededError"})]
        (let [view (render ($ ui/app-root))]
          (try
            (.click fire-event (.getByText screen "+ New"))
            (.change fire-event
                     (.getByPlaceholderText
                      screen "e.g. Morning vitamins, jogged 3 miles")
                     #js {:target #js {:value "Test entry"}})
            (.click fire-event (.getByText screen "Save Entry"))
            (let [alert (.getByRole screen "alert")]
              (is (some? alert))
              (is (.includes (.-textContent alert) "QuotaExceededError")))
            (.click fire-event (.getByText screen "Dismiss"))
            (is (nil? (.queryByRole screen "alert")))
            (finally
              ((js/goog.object.get view "unmount"))
              (.clear js/localStorage))))))))

(deftest dashboard-moved-to-settings-test
  (testing "Dashboard is not in nav-tabs and is accessible from Settings"
    (let [rtl (js/require "@testing-library/react")
          render (.-render rtl)
          screen (.-screen rtl)
          fire-event (.-fireEvent rtl)
          view (render ($ ui/app-root))]
      (try
        (let [nav (.querySelector (.-container view) ".nav-tabs")]
          (is (not (.includes (.-textContent nav) "Dashboard"))))
        (.click fire-event (.getByText screen "Sync / Settings"))
        (.click fire-event (.getByText screen "Open Analytics Dashboard"))
        (is (some? (.getByText screen "SCI Analytics Dashboard")))
        (finally
          ((js/goog.object.get view "unmount"))
          (.clear js/localStorage))))))

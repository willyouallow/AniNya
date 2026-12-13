# `:app`

Главный Android-модуль приложения **AniNya** (`com.aninya.app`), объединяющий все слои (`:core:*`, `:provider:*`, `:data:*`, `:feature:*`):

- **Флейворы (`distribution`):**
  - `full` (`com.aninya.app`, `HAS_EXTENSIONS = true`) — подключает `:provider:aniyomi-bridge`, `FileProvider` (`extensions/` и `updates/`) и встроенный автоапдейтер [`GitHubAppUpdater`](src/full/kotlin/com/aninya/app/updater/GitHubAppUpdater.kt) с проверкой SHA-256.
  - `store` (`com.aninya.app.store`, `HAS_EXTENSIONS = false`) — чистая сборка для F-Droid / RuStore с `NoOpExtensionManager` и [`NoOpAppUpdater`](src/store/kotlin/com/aninya/app/updater/NoOpAppUpdater.kt) (без динамической загрузки APK и `REQUEST_INSTALL_PACKAGES`).
- **Навигация и диплинки:** `AniNyaShell` (type-safe Navigation Compose, адаптивный `NavigationSuiteScaffold`, чистый хаб «Ещё» с карточкой профиля и подэкранами [`SettingsSubScreens`](src/main/kotlin/com/aninya/app/SettingsSubScreens.kt)), `MainActivity` (PiP, `aninya://auth/shikimori`, `aninya://watch`, `aninya://download`), `AniNyaApplication` (`HiltWorkerFactory` + `SmartNotifyWorker`), `AppConfigModule` (OAuth-конфигурация из `local.properties` / GitHub Secrets).
- **Оптимизация релиза:** ABI Splits (`arm64-v8a`, `armeabi-v7a`, `x86_64`), R8/ProGuard-правила ([`proguard-rules.pro`](proguard-rules.pro)) и ART Baseline Profile ([`baseline-prof.txt`](src/main/baseline-prof.txt)) с `androidx.profileinstaller`.

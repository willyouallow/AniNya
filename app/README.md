# `:app`

Основной Android-модуль мобильного приложения **AniNya** (`com.aninya.app`).

- **Флейворы (`distribution`):**
  - `full` (`com.aninya.app`, `BuildConfig.HAS_EXTENSIONS = true`) — релизы GitHub / Telegram / 4PDA с поддержкой Aniyomi Bridge.
  - `store` (`com.aninya.app.store`, `BuildConfig.HAS_EXTENSIONS = false`) — чистое ядро для RuStore / F-Droid.
- **ABI Splits:** раздельные APK под `arm64-v8a`, `armeabi-v7a`, `x86_64`.
- **Точки входа:** `AniNyaApplication` (Hilt + Coil 3 поверх единого `OkHttpClient`) и `MainActivity` (Edge-to-Edge + `NavigationSuiteScaffold`).

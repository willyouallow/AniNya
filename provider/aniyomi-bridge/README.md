# `:provider:aniyomi-bridge`

Изолированный мост совместимости с APK-расширениями **Aniyomi** (`extensions-lib` v14–v16) — подключается **только в `full`-флейворе**:

- `uy.kohesive.injekt.*` — лёгкий бинарно-совместимый runtime-shim `Injekt`, через который расширения получают `Application`, наш единый `NetworkHelper` (с DoH + Split-Routing прокси), `Json` и `ProtoBuf`.
- `eu.kanade.tachiyomi.*` — хост-реализация `AnimeHttpSource`, `ParsedAnimeHttpSource`, `SAnime`, `SEpisode`, `Video`, `Hoster`, `RequestsKt`, `OkHttpExtensionsKt`, `JsoupExtensionsKt`, `RateLimitInterceptor`.
- `AniyomiExtensionManager` — парсинг `index.min.json` репозиториев (`yuzono/anime-repo` и др.), сканирование установленных расширений, проверка SHA-256 подписи (доверие пользователя), загрузка через `PathClassLoader`, скачивание и установка APK через `FileProvider`.
- `AniyomiExtensionAdapter` — безопасная обёртка любого `AnimeCatalogueSource` в контракт `AnimeProvider` с таймаутами, перехватом исключений, нормализацией студий (`VoiceoverExtractor`) и пробросом `headers` / `audioTracks` / `subtitleTracks` в `libmpv`.

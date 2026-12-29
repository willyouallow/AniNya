# `:provider:aniyomi-bridge`

Изолированный мост совместимости с APK-расширениями **Aniyomi** (`extensions-lib` v14–v16) — подключается **только в `full`-флейворе**:

- `uy.kohesive.injekt.*` — лёгкий бинарно-совместимый runtime-shim `Injekt` (с R8-безопасным `ClassTypeReference`), через который расширения получают `Application`, наш единый `NetworkHelper` (с DoH + Split-Routing прокси), `Json` и `ProtoBuf`.
- `eu.kanade.tachiyomi.*` — хост-реализация `AnimeHttpSource`, `ParsedAnimeHttpSource`, `SAnime`, `SEpisode`, `Video`, `Hoster`, `RequestsKt`, `OkHttpExtensionsKt`, `JsoupExtensionsKt`, `RateLimitInterceptor`.
- `AniyomiExtensionManager` — парсинг пользовательских репозиториев `index.min.json`, сканирование установленных расширений, проверка SHA-256 подписи (доверие пользователя), загрузка через `ChildFirstPathClassLoader` (исключает коллизии с R8-классами хоста в релизных сборках), скачивание и установка APK через `FileProvider`.
- `AniyomiExtensionAdapter` — безопасная обёртка любого `AnimeCatalogueSource` в контракт `AnimeProvider` с таймаутами, перехватом исключений, нормализацией студий (`VoiceoverExtractor`) и пробросом `headers` / `audioTracks` / `subtitleTracks` в `libmpv`.
- Одинаковая нумерация используется для списка и получения потока. Поддерживаются повторная нумерация сезонов и дробные номера специальных выпусков. Отмена запроса передаётся вызывающей корутине.

# `:data:tracker`

Модуль мульти-трекеров, комментариев, импорта и бекапов **AniNya**:

- `ShikimoriClient` & `ShikimoriSyncRepository` — OAuth 2.0 (2-click вход через `BuildConfig` / `local.properties` / GitHub Secrets), токены в `SecureTokenStore` (Android Keystore AES-256-GCM), перебор зеркал `.io`/`.rip`/`.one`, 2-Way Sync с пакетной загрузкой метаданных, комментарии с BBCode-спойлерами (`BbCodeParser`).
- `AniListTrackerClient` — OAuth 2.0 Implicit Grant (`aninya://auth/anilist#access_token=...`, без Client Secret) и GraphQL API v2 (`Viewer`, `MediaListCollection`, `SaveMediaListEntry`).
- `MalTrackerClient` — официальный MyAnimeList API v2 с **OAuth 2.0 PKCE `plain`** (`aninya://auth/mal`, без Client Secret), авто-рефрешем токена и 2-Way Sync (`/users/@me/animelist`, `PUT /anime/{id}/my_list_status`).
- `MultiTrackerSyncCoordinator` — единая офлайн-очередь `sync_queue` и синхронизация сразу по всем подключённым трекерам (`Shikimori + AniList + MAL`) со стратегией `max(local, remote)` + `lastModifiedWins`.
- `MalXmlExporter` — экспорт и импорт стандартного **MAL XML** (`.xml` / `.xml.gz`), совместимого с MyAnimeList, AniList, Shikimori, Kitsu и Simkl.
- `AnixartImporter` & `BackupManager` — импорт JSON из Anixart + сжатые `.anibackup.json.gz` бекапы (локальный SAF и WebDAV).
- Локальные правки и очередь записываются одной транзакцией. Отправка идёт партиями по 50 для конкретного аккаунта. После пяти неудач запись остаётся до ручного повтора. Для старых записей без владельца требуется подтверждение. Автокопирование WebDAV включается отдельно для каждого профиля и не переносит доверие к расширениям.
- Настройки показывают время и результат последней фоновой попытки. Проверка RemoteDeletionTest подменяет сетевые ответы через OkHttp и не обращается к учётным записям.
- WebDavBackupTest проверяет запись и восстановление между профилями через перехватчик запросов. Файлы GZIP не зашифрованы. Для копий нужна закрытая папка WebDAV.

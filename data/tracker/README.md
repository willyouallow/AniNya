# `:data:tracker`

Модуль мульти-трекеров, комментариев, импорта и бекапов **AniNya**:

- `ShikimoriClient` & `ShikimoriSyncRepository` — OAuth 2.0 (2-click вход через `BuildConfig` / `local.properties` / GitHub Secrets), токены в `SecureTokenStore` (Android Keystore AES-256-GCM), перебор зеркал `.io`/`.rip`/`.one`, 2-Way Sync с пакетной загрузкой метаданных, комментарии с BBCode-спойлерами (`BbCodeParser`).
- `AniListTrackerClient` — OAuth 2.0 Implicit Grant (`aninya://auth/anilist#access_token=...`, без Client Secret) и GraphQL API v2 (`Viewer`, `MediaListCollection`, `SaveMediaListEntry`).
- `MalTrackerClient` — официальный MyAnimeList API v2 с **OAuth 2.0 PKCE `plain`** (`aninya://auth/mal`, без Client Secret), авто-рефрешем токена и 2-Way Sync (`/users/@me/animelist`, `PUT /anime/{id}/my_list_status`).
- `MultiTrackerSyncCoordinator` — единая офлайн-очередь `sync_queue` и синхронизация сразу по всем подключённым трекерам (`Shikimori + AniList + MAL`) со стратегией `max(local, remote)` + `lastModifiedWins`.
- `MalXmlExporter` — экспорт и импорт стандартного **MAL XML** (`.xml` / `.xml.gz`), совместимого с MyAnimeList, AniList, Shikimori, Kitsu и Simkl.
- `AnixartImporter` & `BackupManager` — импорт JSON из Anixart + сжатые `.anibackup.json.gz` бекапы (локальный SAF и WebDAV).
- `ScheduledBackup` и `BackupWorker` сохраняют отдельные копии профиля в WebDAV по HTTPS. Интервалы в настройках составляют 1, 3 или 7 дней. Задания можно ограничить безлимитными сетями.
- `BackupScheduleMigration` переносит расписание v0.6.0 для основного профиля. У ручной и плановой копий разные имена. Импорт архива не меняет сервер планового копирования, настройки доверия и блокировки устройства.

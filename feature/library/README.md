# `:feature:library`

Библиотека, профиль, статистика, история просмотров, синхронизация и бекапы:

- `LibraryScreen` / `LibraryViewModel` — списки со счётчиками статусов, FTS4-поиском, сортировкой, полосой прогресса, кнопкой быстрого **`+1`** (с автопереводом в «Просмотрено» и очередью для всех подключённых трекеров) и `PullToRefresh` мульти-трекерной синхронизацией.
- `ProfileStatsScreen` / `ProfileStatsViewModel` — профиль, 2×2 KPI-статистика (тайтлы, серии, часы/дни просмотра, средняя оценка), распределение по статусам, топ-8 любимых жанров и хронологическая **История просмотров** с запуском серии в 1 тап.
- `SyncAndBackupScreen` / `SyncAndBackupViewModel` — OAuth 2.0 авторизация и 2-Way Sync для **Shikimori**, **AniList** (`aninya://auth/anilist`) и **MyAnimeList PKCE** (`aninya://auth/mal`), кнопка «Синхронизировать все трекеры», экспорт/импорт **MAL XML** (`.xml`/`.xml.gz`), мастер импорта Anixart JSON и локальные/WebDAV бекапы `.anibackup.json.gz`.

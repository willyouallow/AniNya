# `:feature:library`

Библиотека, профиль, статистика, история просмотров, синхронизация и бекапы:

- `LibraryScreen` / `LibraryViewModel` — списки со счётчиками статусов, FTS4-поиском, сортировкой, полосой прогресса, кнопкой быстрого **`+1`** (с автопереводом в «Просмотрено» и очередью Shikimori) и `PullToRefresh` синхронизацией.
- `ProfileStatsScreen` / `ProfileStatsViewModel` — профиль Shikimori, 2×2 KPI-статистика (тайтлы, серии, часы/дни просмотра, средняя оценка), распределение по статусам, топ-8 любимых жанров и хронологическая **История просмотров** с запуском серии в 1 тап.
- `SyncAndBackupScreen` / `SyncAndBackupViewModel` — вход в Shikimori в 2 клика (OAuth 2.0 + диплинк `aninya://auth/shikimori` + авто-синк), мастер импорта Anixart JSON и локальные/WebDAV бекапы `.anibackup.json.gz`.

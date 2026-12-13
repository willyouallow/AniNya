# `:feature:library`

Библиотека, профиль, статистика, история просмотров, синхронизация и бекапы:

- `LibraryScreen` / `LibraryViewModel` — списки со счётчиками статусов, **пользовательские коллекции/папки с эмодзи** (`+ Папка`, фильтрация, удаление), FTS4-поиск, сортировка, полоса прогресса, кнопка быстрого **`+1`** и `PullToRefresh` мульти-трекерная синхронизация.
- `ProfileStatsScreen` / `ProfileStatsViewModel` / `AnimePassportGenerator` — профиль, вычисляемый **архетип зрителя**, 2×2 KPI-статистика, распределение по статусам, топ-8 жанров, **генератор карточки «Аниме-паспорт 9:16»** (`1080×1920` PNG для Telegram/Stories) и хронологическая **История просмотров**.
- `SyncAndBackupScreen` / `SyncAndBackupViewModel` — OAuth 2.0 авторизация и 2-Way Sync для **Shikimori**, **AniList** (`aninya://auth/anilist`) и **MyAnimeList PKCE** (`aninya://auth/mal`), кнопка «Синхронизировать все трекеры», экспорт/импорт **MAL XML** (`.xml`/`.xml.gz`), мастер импорта Anixart JSON и локальные/WebDAV бекапы `.anibackup.json.gz`.

# `:feature:library`

Библиотека пользователя, синхронизация и миграция **AniNya**:

- `LibraryScreen` / `LibraryViewModel` — вкладки статусов со счётчиками, мгновенный FTS4-поиск по локальной базе (`anime_fts`), сортировка (`Недавние` / `По названию` / `По оценке`) и быстрая кнопка синхронизации с Shikimori.
- `SyncAndBackupScreen` / `SyncAndBackupViewModel`:
  - **Shikimori OAuth 2.0 + 2-Way Sync** (диплинк `aninya://auth/shikimori` и OOB-код, индикатор офлайн-очереди `sync_queue`).
  - **Мастер импорта из Anixart (JSON)** с прогрессом сопоставления и превью совпадений.
  - **Бекапы `.anibackup.json.gz`** — локальный экспорт/импорт через SAF и облачная синхронизация по **WebDAV**.

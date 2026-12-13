# `:core:database`

Offline-first база данных **Room** с экспортом схем миграций (`schemas/`):

- `anime_cache` + `anime_fts` (FTS4) — канонический кэш метаданных тайтлов и мгновенный полнотекстовый поиск.
- `library_entry` — списки пользователя, любимый источник и студия озвучки для уведомлений.
- `episode_progress` — прогресс просмотра с ключом `(animeId, episodeNumber)`, независимый от сайта-источника.
- `source_title_mapping` — автоматические и ручные привязки мета-тайтла к записям в расширениях Aniyomi.
- `sync_queue` — офлайн-очередь мутаций для двусторонней синхронизации с Shikimori.
- `download_entry` — состояние офлайн-загрузок HLS/MKV.
- `user_collection` + `collection_anime_cross_ref` (миграция v1→v2) — пользовательские коллекции/папки с эмодзи и привязкой тайтлов (`CollectionDao`).

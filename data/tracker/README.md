# `:data:tracker`

Синхронизация, соцслой без собственного сервера, импорт из Anixart и резервное копирование **AniNya**:

- `ShikimoriClient` + `ShikimoriSyncRepository` — OAuth 2.0 авторизация (с шифрованием токенов в Android Keystore AES-256-GCM и автоматическим перебором зеркал `.one`/`.io`/`.rip`), офлайн-очередь `sync_queue` и двусторонняя синхронизация списков (`max(localEpisodes, remoteEpisodes)` + `lastModifiedWins`).
- `BbCodeParser` — разбор комментариев Shikimori с выделением интерактивных спойлеров (`[spoiler]`) и цитат (`[quote]`).
- `AnixartImporter` — парсер JSON-выгрузок Anixart (формат списков по статусам и плоских закладок), сопоставление с каталогом через Jaro-Winkler, превью совпадений и запись в Room / очередь Shikimori.
- `BackupManager` — полный экспорт/импорт БД и настроек в компактный `.anibackup.json.gz` (локально через SAF и в облако по **WebDAV**).

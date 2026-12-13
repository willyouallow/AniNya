# `:data:catalog`

Гибридный слой каталога, метаданных и локального прогресса AniNya:

- `CatalogRepository` — объединяет живой каталог **AniLiberty**, обогащение панорамных HD-баннеров из **AniList GraphQL** (`AniListClient`) и offline-first кэширование в **Room** (`AnimeDao`, `LibraryDao`, `EpisodeProgressDao`).
- Предоставляет реактивные потоки `observeContinueWatching()`, `observeEpisodeProgress()`, `observeLibraryEntry()` и сохранение доминирующего цвета постера (`seedColorArgb`).

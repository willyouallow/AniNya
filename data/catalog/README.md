# `:data:catalog`

Гибридный слой каталога, метаданных и мульти-источников **AniNya**:

- `ShikimoriCatalogClient` — GraphQL-клиент полной базы Shikimori (`/api/graphql`, 25 000+ аниме) с перебором зеркал (`.io`/`.rip`/`.one`), поддержкой всех фильтров/сортировок, пагинации, жанров и пакетной загрузки `fetchByIds` (по 50 шт.) для полной синхронизации списков пользователя.
- `AniListClient` — GraphQL-клиент AniList для подгрузки панорамных HD-баннеров, резервных оценок, сэйю и покадровых превью серий (`streamingEpisodes`).
- `EpisodeMetadataEnricher` — каскадное обогащение серий внешних расширений (превью, русские названия, длительность и OP/ED таймкоды: AniLiberty → AniList `streamingEpisodes` с автокоррекцией сдвига сезонов → скриншоты Shikimori).
- `CatalogRepository` — объединяет **Shikimori** + **AniLiberty** + **AniList** + **Aniyomi-расширения** и локальный кэш **Room**:
  - `loadCatalog(filter, page)` — пагинация и фильтрация по выбранной базе (`SHIKIMORI` / `ANILIBERTY`).
  - `loadAnimeDetails(animeId)` — работает с любыми ID (`libria:<id>` и `shiki:<id>`), автоматически матчит релиз AniLiberty или позволяет переключиться на Aniyomi-расширение.
  - `ensureShikimoriAnimesCached(ids)` — пакетно догружает все тайтлы из аккаунта Shikimori в `anime_cache`.
- `TraceMoeClient` — клиент распознавания аниме по кадру/скриншоту (`https://api.trace.moe/search?anilistInfo&cutBorders`) с пакетным обогащением русских названий и постеров через `ShikimoriCatalogClient`.
- AnimeIdentityIndex сопоставляет внешние идентификаторы внутри их пространств имён. Идентификаторы и записи библиотеки читаются пакетами. Неоднозначные совпадения названия при выборе источника отклоняются.

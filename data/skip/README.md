# `:data:skip`

Модуль определения таймкодов опенингов, эндингов и рекапов (**OP / ED / Recap**):

- `SkipRepository` объединяет источники по приоритету:
  1. Точные таймкоды `opening` / `ending` из провайдера (`AniLiberty`).
  2. Запрос к публичному **AniSkip API v2** (`https://api.aniskip.com/v2`) по `malId + episodeNumber` через единый `OkHttpClient` (с DoH и прокси) с поддержкой нескольких сегментов одного типа.
  3. Фоллбэк на MKV-главы (`SkipRepository.chaptersToSkipSegments` → `SkipSource.CHAPTERS`), если провайдер и AniSkip не вернули таймкоды.
- Ограниченный LRU-кэш (до 200 записей) с ключом `(malId, episodeNumber, hasRealDuration)` и negative-кэшированием ответов HTTP 404.

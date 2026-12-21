# `:core:common`

Общие базовые утилиты и примитивы, не зависящие от UI и источников данных:

- `AppResult` / `AppError` — единая обработка ошибок, включая блокировки доменов (`BlockedOrMirrorRequired`) и Cloudflare-челленджи.
- `CoroutinesModule` — Hilt-квалификаторы `@IoDispatcher`, `@DefaultDispatcher`, `@ApplicationScope`.
- `TitleNormalizer` — нормализация кириллицы/латиницы и метрика `jaroWinklerSimilarity` для сопоставления тайтлов с расширениями.
- `AppDiagnosticsLog` — потокобезопасный кольцевой журнал диагностики (до 200 записей) с автоматическим редактированием токенов, паролей и cookie.

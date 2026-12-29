# `:core:common`

Общие базовые утилиты и примитивы, не зависящие от UI и источников данных:

- `AppResult` / `AppError` — единая обработка ошибок, включая блокировки доменов (`BlockedOrMirrorRequired`) и Cloudflare-челленджи.
- `CoroutinesModule` — Hilt-квалификаторы `@IoDispatcher`, `@DefaultDispatcher`, `@ApplicationScope`.
- `TitleNormalizer` — нормализация кириллицы/латиницы и метрика `jaroWinklerSimilarity` для сопоставления тайтлов с расширениями.
- LocalProfiles хранит выбор локального профиля. AppMessages и ресурсы values, values-en задают сообщения для Android и фоновых задач. Согласованность параметров проверяет scripts/check_strings.py.

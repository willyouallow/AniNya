# `build-logic`

Composite build с convention-плагинами Gradle для единообразной конфигурации модулей **AniNya**:

- `aninya.android.application` — настройки Android Application (`compileSdk`/`targetSdk`/`minSdk`, JVM 17, Coroutines opt-in).
- `aninya.android.library` — настройки Android Library + `consumer-rules.pro`.
- `aninya.android.compose` — подключение Compose Compiler, Compose BOM и Material 3.
- `aninya.android.hilt` — Hilt DI + KSP.
- `aninya.android.room` — Room + KSP + экспорт схем миграций в `schemas/`.
- Для JVM-тестов подключается testing/messages. Загрузчик читает те же строки из XML, что и Android, и передаёт их через MessageResolver.

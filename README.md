# AniNya

Современный open-source Android-клиент для просмотра аниме на русском языке на **Kotlin + Jetpack Compose (Material 3 Expressive)** с плеером **`libmpv` + Anime4K**, гибридным каталогом (**AniLiberty API v3 + Shikimori + AniList**), мостом расширений **Aniyomi** и встроенными инструментами обхода блокировок (DoH, SOCKS5/HTTP Split-Routing, удалённые зеркала).

## Модульная структура (Спринт 0)

- `build-logic/` — convention-плагины Gradle (`aninya.android.*`).
- `:app` — мобильное приложение (`full` / `store` flavors, ABI splits, адаптивная навигация).
- `:core:common` — `AppResult`/`AppError`, корутины, `TitleNormalizer` (Jaro-Winkler).
- `:core:model` — доменные модели аниме, библиотеки, сети и настроек плеера.
- `:core:datastore` — `SettingsRepository` (DataStore) и `SecureTokenStore` (Android Keystore AES-256-GCM).
- `:core:database` — offline-first база Room (6 таблиц + FTS4-поиск).
- `:core:network` — единый `OkHttpClient`, DoH, `DynamicProxySelector` (Split-Routing), `MirrorConfigManager`, Coil 3 `ImageLoader`.
- `:core:designsystem` — OLED-тема, `DynamicPosterTheme`, фирменный логотип и выразительные M3-компоненты.

## Сборка

```bash
# Full-сборка (GitHub / 4PDA / Telegram)
./gradlew assembleFullDebug

# Store-сборка (RuStore / F-Droid)
./gradlew assembleStoreDebug

# Unit-тесты
./gradlew testFullDebugUnitTest
```

## Лицензия

Проект распространяется под лицензией **GNU General Public License v3.0 (GPL-3.0)**.

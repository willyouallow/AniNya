# AniNya

Современный open-source Android-клиент для просмотра аниме на русском языке на **Kotlin + Jetpack Compose (Material 3 Expressive)** с нативным плеером **`libmpv`**, гибридным каталогом (**AniLiberty API + AniList HD-баннеры + Shikimori**), мостом расширений **Aniyomi** и встроенными инструментами обхода блокировок (DoH, SOCKS5/HTTP Split-Routing, удалённые зеркала).

## Модульная структура (Спринт 4)

- `build-logic/` — convention-плагины Gradle (`aninya.android.*`).
- `:app` — мобильное приложение (`full` / `store` flavors, ABI splits, type-safe Navigation Compose, PiP, `FileProvider` в `full`, диплинк `aninya://auth/shikimori`).
- `:core:common` — `AppResult`/`AppError`, корутины, `TitleNormalizer` (Jaro-Winkler).
- `:core:model` — доменные модели аниме, серий, библиотеки, сети и плеера.
- `:core:datastore` — `SettingsRepository` (DataStore) и `SecureTokenStore` (Android Keystore AES-256-GCM).
- `:core:database` — offline-first база Room (6 таблиц + FTS4-поиск + `source_title_mapping` + `sync_queue`).
- `:core:network` — единый `OkHttpClient`, DoH, `DynamicProxySelector` (Split-Routing), `MirrorConfigManager`, Coil 3 `ImageLoader`.
- `:core:designsystem` — OLED-тема, `DynamicPosterTheme`, фирменный логотип и выразительные M3-компоненты.
- `:core:player` — `PlayerEngine`, `MpvPlayerEngine` (`libmpv` + `ffmpeg-kit`), `Anime4kShaderManager` (GLSL v4), `PlayerMediaSessionController` и `ExternalPlayerLauncher`.
- `:provider:api` — единый контракт `AnimeProvider`, `ExtensionManager` (+ `NoOpExtensionManager` для `store`), `SourceTitleMatcher`, `VoiceoverExtractor`.
- `:provider:aniliberty` — нативный клиент открытого API **AniLiberty** (новинки, каталог, поиск, расписание, HLS `480p`/`720p`/`1080p`, таймкоды OP/ED).
- `:provider:aniyomi-bridge` *(только `full`)* — хост-шим `eu.kanade.tachiyomi.*` (v14–v16) + `uy.kohesive.injekt.*`, парсер `index.min.json`, проверка SHA-256 подписи, `PathClassLoader` и изолированный `AniyomiExtensionAdapter`.
- `:data:catalog` — гибридный `CatalogRepository` (AniLiberty + AniList HD-баннеры + мульти-провайдерная матрица + ручная привязка + Room-кэш).
- `:data:skip` — `SkipRepository` + `AniSkipClient` (приоритет AniLiberty → AniSkip API v2 для OP/ED/Recap).
- `:data:tracker` — `ShikimoriClient` + `ShikimoriSyncRepository` (OAuth 2.0 + 2-Way Sync + офлайн-очередь `sync_queue` + зеркала), `BbCodeParser` (спойлеры), `AnixartImporter` (JSON → Room/Shikimori) и `BackupManager` (`.anibackup.json.gz` + WebDAV).
- `:feature:home` — главный экран (Hero-баннер, «Продолжить», онгоинги, свежие релизы).
- `:feature:catalog` — поиск с debounce, фильтры и календарь онгоингов по дням недели.
- `:feature:details` — карточка тайтла с `DynamicPosterTheme` (`Palette`), матрицей «Источник × Озвучка», ручной привязкой, закладками, сериями и живыми комментариями Shikimori (интерактивные спойлеры + отправка).
- `:feature:player` — продвинутый `libmpv`-плеер: жесты (яркость/громкость/перемотка/2x-удержание), «−5с + субтитры», дорожки и ASS-субтитры, Anime4K v4 на лету, автопропуск OP/ED, PiP, `MediaSession` и внешний плеер.
- `:feature:extensions` — менеджер репозиториев Aniyomi (`yuzono` и кастомные), установка/доверие/удаление APK-расширений и настройка глобального приоритета студий озвучки.
- `:feature:library` — библиотека со счётчиками статусов, FTS4-поиском, сортировкой, а также экран `SyncAndBackupScreen` (Shikimori OAuth, мастер импорта из Anixart и локальные/WebDAV бекапы).

## Сборка

```bash
# Full-сборка (GitHub / 4PDA / Telegram)
./gradlew assembleFullDebug

# Store-сборка (RuStore / F-Droid — без динамической загрузки APK)
./gradlew assembleStoreDebug

# Unit-тесты
./gradlew :core:common:testDebugUnitTest :core:network:testDebugUnitTest :core:player:testDebugUnitTest :provider:api:testDebugUnitTest :provider:aniyomi-bridge:testDebugUnitTest :data:skip:testDebugUnitTest :data:tracker:testDebugUnitTest
```

## Лицензия

Проект распространяется под лицензией **GNU General Public License v3.0 (GPL-3.0)**.

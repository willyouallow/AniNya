# AniNya

Современный open-source Android-клиент для просмотра аниме на русском языке на **Kotlin + Jetpack Compose (Material 3 Expressive)** с нативным плеером **`libmpv`**, гибридным каталогом (**AniLiberty API + AniList HD-баннеры + Shikimori**), мостом расширений **Aniyomi** и встроенными инструментами обхода блокировок (DoH, SOCKS5/HTTP Split-Routing, удалённые зеркала).

## Модульная структура (Спринт 2)

- `build-logic/` — convention-плагины Gradle (`aninya.android.*`).
- `:app` — мобильное приложение (`full` / `store` flavors, ABI splits, type-safe Navigation Compose, PiP-интеграция).
- `:core:common` — `AppResult`/`AppError`, корутины, `TitleNormalizer` (Jaro-Winkler).
- `:core:model` — доменные модели аниме, серий, библиотеки, сети и плеера.
- `:core:datastore` — `SettingsRepository` (DataStore) и `SecureTokenStore` (Android Keystore AES-256-GCM).
- `:core:database` — offline-first база Room (6 таблиц + FTS4-поиск).
- `:core:network` — единый `OkHttpClient`, DoH, `DynamicProxySelector` (Split-Routing), `MirrorConfigManager`, Coil 3 `ImageLoader`.
- `:core:designsystem` — OLED-тема, `DynamicPosterTheme`, фирменный логотип и выразительные M3-компоненты.
- `:core:player` — `PlayerEngine`, `MpvPlayerEngine` (`libmpv` + `ffmpeg-kit`), `Anime4kShaderManager` (GLSL v4), `PlayerMediaSessionController` и `ExternalPlayerLauncher`.
- `:provider:api` — единый контракт `AnimeProvider`, `SourceTitleMatcher`, `VoiceoverExtractor`.
- `:provider:aniliberty` — нативный клиент открытого API **AniLiberty** (новинки, каталог, поиск, расписание, HLS `480p`/`720p`/`1080p`, таймкоды OP/ED).
- `:data:catalog` — гибридный `CatalogRepository` (AniLiberty + AniList HD-баннеры + Room-кэш + «Продолжить» + закладки).
- `:data:skip` — `SkipRepository` + `AniSkipClient` (приоритет AniLiberty → AniSkip API v2 для OP/ED/Recap).
- `:feature:home` — главный экран (Hero-баннер, «Продолжить», онгоинги, свежие релизы).
- `:feature:catalog` — поиск с debounce, фильтры и календарь онгоингов по дням недели.
- `:feature:details` — карточка тайтла с `DynamicPosterTheme` (`Palette`), озвучками, закладками и списком серий.
- `:feature:player` — продвинутый `libmpv`-плеер: жесты (яркость/громкость/перемотка/2x-удержание), «−5с + субтитры», дорожки и ASS-субтитры, Anime4K v4 на лету, автопропуск OP/ED, PiP, `MediaSession` и внешний плеер.

## Сборка

```bash
# Full-сборка (GitHub / 4PDA / Telegram)
./gradlew assembleFullDebug

# Store-сборка (RuStore / F-Droid)
./gradlew assembleStoreDebug

# Unit-тесты
./gradlew :core:common:testDebugUnitTest :core:network:testDebugUnitTest :core:player:testDebugUnitTest :provider:api:testDebugUnitTest :data:skip:testDebugUnitTest
```

## Лицензия

Проект распространяется под лицензией **GNU General Public License v3.0 (GPL-3.0)**.

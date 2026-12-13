# AniNya

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF.svg)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203%20Expressive-4285F4.svg)](https://developer.android.com/jetpack/compose)
[![Min SDK](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84.svg)](https://developer.android.com)

Современный open-source Android-клиент для каталога и просмотра аниме на русском языке, написанный с нуля на **Kotlin + Jetpack Compose (Material 3 Expressive)** с нативным плеером **`libmpv`**, встроенными шейдерами **Anime4K v4**, двусторонней мульти-трекерной синхронизацией (**Shikimori + AniList + MyAnimeList**), офлайн-загрузками HLS и встроенными сетевыми инструментами.

---

## Возможности (v0.3.0)

- **Умный каталог, главная и карточка тайтла:**
  - Полная гибридная база **Shikimori GraphQL (25 000+ аниме)** + **AniLiberty** (мгновенная встроенная озвучка) + **AniList** HD-баннеры.
  - Бесконечная прокрутка, `ModalBottomSheet`-фильтры (сортировка, жанры, статус, тип, сезон, год, минимальный рейтинг `7+`/`8+`/`9+`), история поиска, кнопка **«Случайное аниме»** и умный **Календарь онгоингов** (`Сегодня / Пн..Вс / Вся неделя`).
  - Живая Главная: свайпаемая **Hero-карусель**, «Продолжить», «Выходит сегодня», персональные **«Рекомендации для тебя»**, Топ рейтинга, Фильмы, Shimmer-скелетоны и Pull-to-Refresh.
  - Богатая карточка: динамическая OLED-тема от постера (`Palette`), **оценка 1–10 ★** и прогресс серий, **таймер до следующей серии**, студия/трейлеры, **Хронология и связанные**, **Похожие аниме**, переключение **Список / Сетка серий + сортировка** и «Поделиться».
- **Плеер `libmpv` + Anime4K v4:**
  - Аппаратное декодирование (`hwdec=mediacodec-copy`), переключение аудиодорожек и ASS/SSA-субтитров (`aid`/`sid`, масштаб, задержка).
  - 7 встроенных MIT-шейдеров **Anime4K v4** с переключением пресетов на лету (*Выкл / Быстрый S / Mode A / Mode A+A*) и авто-фоллбэком при сбое GPU.
  - Жесты (яркость, громкость, плавная перемотка, двойной тап ±10с, **удержание 2.0x**), кнопка **«−5 сек + субтитры на 8с»**, **PiP** с кнопками управления, `MediaSession` и открытие во внешнем плеере (MPV/VLC/MX).
  - Автопропуск опенингов/эндингов (**AniLiberty API** → **AniSkip API v2**) с отменой за 5 секунд и **авто-скробблинг** при просмотре ≥ 85% серии сразу во все подключённые трекеры.
- **Профиль, библиотека и мульти-трекеры:**
  - Offline-first библиотека (Room + FTS4-поиск + быстрый **`+1`** на карточках + полоса прогресса).
  - Экран **Профиля и Статистики** (часы/дни просмотра, средняя оценка, распределение списков, топ-8 жанров, **История просмотров**).
  - **Shikimori OAuth 2.0 (вход в 2 клика) + полный 2-Way Sync** (пакетная загрузка метаданных через GraphQL, токены в Android Keystore AES-256-GCM, офлайн-очередь `sync_queue`, автоматический перебор зеркал `.io`/`.rip`/`.one`).
  - **AniList OAuth 2.0 + GraphQL v2 2-Way Sync** (`aninya://auth/anilist`, без Client Secret, маппинг по `idMal`).
  - **MyAnimeList API v2 OAuth 2.0 PKCE + 2-Way Sync** (`aninya://auth/mal`, без Client Secret, автообновление refresh token).
  - **Единая синхронизация всех трекеров** (`MultiTrackerSyncCoordinator`) в 1 нажатие + экспорт/импорт стандартного **MAL XML** (`.xml` / `.xml.gz`).
  - Живые **комментарии Shikimori** в карточке тайтла с кликабельными спойлерами (`BbCodeParser`) и отправкой отзывов.
  - **Мастер импорта из Anixart** (JSON → Jaro-Winkler матчинг → превью → Room/Shikimori) и **бекапы** `.anibackup.json.gz` (локально SAF и по **WebDAV**).
- **Офлайн-загрузки и умные уведомления:**
  - Фоновая загрузка прямых MP4/MKV (`OkHttp` с докачкой `Range`) и HLS `.m3u8` (парсинг сегментов + быстрый ремукс `-c copy` через `ffmpeg-kit` с субтитрами).
  - **Smart Auto-Download** следующих `1–5` серий по Wi-Fi + автоудаление просмотренных на 85%.
  - **Умные пуши строго по выбранной студии** (`SmartNotifyWorker`) с кнопками **«Смотреть»** и **«Скачать»**.
- **Сеть и модульность:**
  - Единый `OkHttpClient` (API, расширения, Coil 3, загрузчик) с **DNS-over-HTTPS** (Cloudflare / Quad9 / AdGuard), **SOCKS5/HTTP прокси со Split-Routing** и диагностикой зеркал.
  - Два флейвора: **`full`** (GitHub Releases — пользовательские расширения Aniyomi с проверкой SHA-256 + встроенный автоапдейтер) и **`store`** (F-Droid / RuStore — без динамической загрузки кода).

---

## Архитектура

```mermaid
flowchart TD
    APP[":app (full / store flavors, Navigation, PiP, Auto-Updater)"]
    APP --> FEAT[":feature:home, catalog, details, player, library, downloads, extensions"]
    FEAT --> DATA[":data:catalog, skip, tracker, download"]
    DATA --> PROV[":provider:api, aniliberty, aniyomi-bridge (full only)"]
    DATA --> CORE[":core:common, model, database, datastore, network, player, designsystem"]
    PROV --> CORE
```

### Модули проекта

| Модуль | Назначение |
| :--- | :--- |
| `build-logic/` | Convention-плагины Gradle (`aninya.android.*`) |
| `:app` | Точка входа, `full`/`store` флейворы, ABI splits, R8, Baseline Profile, автоапдейтер |
| `:core:common` | `AppResult`/`AppError`, корутины, `TitleNormalizer` (Jaro-Winkler) |
| `:core:model` | Доменные модели каталога, библиотеки, сети, плеера и настроек |
| `:core:datastore` | `SettingsRepository` (DataStore) и `SecureTokenStore` (Android Keystore AES-256-GCM) |
| `:core:database` | Offline-first Room (6 таблиц + `anime_fts` FTS4 + `sync_queue` + `download_task`) |
| `:core:network` | Единый `OkHttpClient`, DoH, `DynamicProxySelector` (Split-Routing), `MirrorConfigManager`, Coil 3 |
| `:core:designsystem` | OLED-тема, `DynamicPosterTheme`, логотип и M3-компоненты |
| `:core:player` | `MpvPlayerEngine` (`libmpv` + `ffmpeg-kit`), `Anime4kShaderManager`, `PlayerMediaSessionController` |
| `:provider:api` | Контракт `AnimeProvider`, `ExtensionManager`, `SourceTitleMatcher`, `VoiceoverExtractor` |
| `:provider:aniliberty` | Клиент открытого API AniLiberty (каталог, расписание, HLS, таймкоды OP/ED) |
| `:provider:aniyomi-bridge` | *(Только `full`)* Хост-шим `eu.kanade.tachiyomi.*` (v14–v16) + `PathClassLoader` + проверка SHA-256 |
| `:data:catalog` | Гибридный `CatalogRepository` (Shikimori GraphQL + AniLiberty + AniList + Room-кэш) |
| `:data:skip` | `SkipRepository` + `AniSkipClient` (OP/ED/Recap) |
| `:data:tracker` | `ShikimoriClient`, `AniListTrackerClient`, `MalTrackerClient`, `MultiTrackerSyncCoordinator`, `MalXmlExporter`, `BbCodeParser`, `AnixartImporter`, `BackupManager` |
| `:data:download` | `DownloadEpisodeWorker` (HLS + `ffmpeg-kit`), `DownloadRepository`, `SmartNotifyWorker` |
| `:feature:*` | Экраны `home`, `catalog`, `details`, `player`, `library`, `downloads`, `extensions` |

---

## Сборка из исходников

Требуется **JDK 21** и Android SDK (`compileSdk = 37.2`, `minSdk = 26`).

```bash
# 1. Полная отладочная сборка (с раздельными ABI APK)
./gradlew assembleFullDebug

# 2. Store-сборка (F-Droid / RuStore — без динамической загрузки APK и автоапдейтера)
./gradlew assembleStoreDebug

# 3. Релизная R8-минифицированная сборка с привязкой GitHub-автоапдейтера
./gradlew assembleFullRelease \
  -PaninyaGithubRepo="<owner>/<repo>" \
  -PaninyaKeystorePath="/path/to/release.jks" \
  -PaninyaKeystorePassword="..." \
  -PaninyaKeyAlias="..." \
  -PaninyaKeyPassword="..."

# 4. Запуск всех 10 наборов unit-тестов
./gradlew \
  :core:common:testDebugUnitTest \
  :core:network:testDebugUnitTest \
  :core:player:testDebugUnitTest \
  :provider:api:testDebugUnitTest \
  :provider:aniyomi-bridge:testDebugUnitTest \
  :data:catalog:testDebugUnitTest \
  :data:skip:testDebugUnitTest \
  :data:tracker:testDebugUnitTest \
  :data:download:testDebugUnitTest \
  :app:testFullDebugUnitTest
```

### Автоматическая публикация релизов на GitHub

Workflow [`.github/workflows/release.yml`](.github/workflows/release.yml) автоматически запускает все тесты, собирает R8-оптимизированные `full` и `store` APK по ABI, считает `SHA256SUMS.txt` и публикует **GitHub Release** при пуше тега `v*.*.*`.

Для подписи релизов и входа в трекеры в 2 клика добавьте в **Settings → Secrets and variables → Actions**:
- `ANINYA_KEYSTORE_BASE64` — ваш `.jks` в base64 (`base64 -w0 release.jks`)
- `ANINYA_KEYSTORE_PASSWORD`
- `ANINYA_KEY_ALIAS`
- `ANINYA_KEY_PASSWORD`
- `SHIKIMORI_CLIENT_ID` / `SHIKIMORI_CLIENT_SECRET` *(опционально — вход в Shikimori в 2 клика)*
- `ANILIST_CLIENT_ID` *(опционально — вход в AniList в 2 клика, секрет не требуется)*
- `MAL_CLIENT_ID` *(опционально — вход в MyAnimeList через PKCE в 2 клика, секрет не требуется)*

---

## Настройка в приложении

1. **Сеть (вкладка «Ещё»):** включите **DoH** (Cloudflare / Quad9 / AdGuard) или **SOCKS5/HTTP прокси** с галочкой **Split-Routing** (проксирует только домены метаданных, оставляя видеопоток напрямую).
2. **Трекеры (Shikimori, AniList, MyAnimeList):** откройте **«Ещё → Трекеры, Импорт и Бекапы»** и подключите нужные аккаунты по OAuth 2.0 (Redirect URI: `aninya://auth/shikimori`, `aninya://auth/anilist`, `aninya://auth/mal`). Также доступен экспорт/импорт универсального **MAL XML** (`.xml` / `.xml.gz`).
3. **Пользовательские расширения (`full`-версия):** приложение **не содержит** встроенных ссылок на сторонние репозитории расширений; пользователь может самостоятельно добавить URL совместимого `index.min.json` и подтвердить SHA-256 подпись каждого APK.

---

## Отказ от ответственности (Disclaimer)

**AniNya** — это открытый клиент и видеоплеер. Разработчики проекта **не размещают, не хранят и не распространяют** какой-либо видео- или аудиоконтент и не аффилированы со сторонними сервисами или пользовательскими расширениями. Пользователь самостоятельно несёт ответственность за подключаемые источники и соблюдение законодательства своей страны.

## Лицензия

Проект распространяется под лицензией **GNU General Public License v3.0 (GPL-3.0)** — подробности в файле [LICENSE](LICENSE).
Встроенные шейдеры **Anime4K v4** распространяются по лицензии **MIT** (см. `core/player/src/main/assets/shaders/LICENSE-Anime4K.txt`).

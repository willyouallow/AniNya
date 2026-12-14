# AniNya

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF.svg)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203%20Expressive-4285F4.svg)](https://developer.android.com/jetpack/compose)
[![Min SDK](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84.svg)](https://developer.android.com)

Современный open-source Android-клиент для каталога и просмотра аниме на русском языке, написанный с нуля на **Kotlin + Jetpack Compose (Material 3 Expressive)** с нативным плеером **`libmpv`**, встроенными шейдерами **Anime4K v4**, двусторонней мульти-трекерной синхронизацией (**Shikimori + AniList + MyAnimeList**), офлайн-загрузками HLS и встроенными сетевыми инструментами.

---

## Возможности (v0.4.0)

- **Умный каталог, «Вау-фишки» и карточка тайтла:**
  - Полная гибридная база **Shikimori GraphQL (25 000+ аниме)** + **AniLiberty** (мгновенная встроенная озвучка) + **AniList** HD-баннеры.
  - **Поиск по скриншоту (`trace.moe`)** — загрузи кадр или нажми *«Поделиться → AniNya»* на любой картинке, чтобы за секунду найти аниме, серию и таймкод.
  - **Tinder-свайпер «Что посмотреть?»** — 8 пресетов настроения, свайп вправо добавляет в «В планах» (+ синк трекеров), влево пропускает, вверх открывает просмотр.
  - Бесконечная прокрутка, `ModalBottomSheet`-фильтры, история поиска, быстрый поиск из верхней панели и 3-шаговый онбординг.
  - Богатая карточка: динамическая OLED-тема от постера (`Palette`), **оценка 1–10 ★**, **таймер до следующей серии**, **Персонажи и японские сэйю**, **Хронология и связанные**, **Похожие аниме**, режим **«🛡️ Анти-спойлер»**, **массовое скачивание сезона** и отметка **«Просмотрено до N серии»**.
- **Плеер `libmpv` Pro + Anime4K v4 + Кинотеатр вдвоём:**
  - Аппаратное декодирование (`hwdec=auto-safe`), аудиодорожки, ASS/SSA и **внешние субтитры (`.ass`/`.srt`/`.vtt`)**, масштаб видео (**Fit / Fill (Zoom) / Stretch / 16:9**), **таймер сна** (*После серии / 15–60 мин*) и переключатель серий внутри плеера.
  - **Чистый скриншот кадра напрямую из `libmpv`** (*на обои* или *с субтитрами* → `Pictures/AniNya` + «Поделиться»).
  - **«Кинотеатр вдвоём» (Watch Together / SyncPlay):** синхронный просмотр по коду комнаты `NYA-XXXX` и ссылке `aninya://room/...` без своего сервера + летающие эмодзи-реакции и живой мини-чат поверх видео.
  - 7 встроенных MIT-шейдеров **Anime4K v4**, жесты (яркость, громкость, перемотка, удержание 2.0x), «−5 сек + субтитры», **PiP**, автопропуск OP/ED с цветными маркерами на таймлайне и **настраиваемый авто-скробблинг (75–95%)**.
- **Профиль, коллекции и мульти-трекеры:**
  - Offline-first библиотека (Room v3 + unicode61 FTS4-поиск + **пользовательские коллекции/папки с эмодзи** + быстрый **`+1`**).
  - Экран **Профиля и Статистики** с **архетипом зрителя**, историей просмотров и генератором карточки **«Аниме-паспорт 9:16»** (`1080×1920` PNG для Telegram/Stories).
  - **Shikimori + AniList + MyAnimeList (PKCE)** OAuth 2.0 вход в 2 клика + единый 2-Way Sync, экспорт/импорт **MAL XML**, живые комментарии Shikimori, импорт Anixart JSON и бекапы `.anibackup.json.gz` (SAF + WebDAV, включая коллекции).
- **Офлайн-загрузки и умные уведомления:**
  - Фоновая загрузка прямых MP4/MKV (`OkHttp` с докачкой `Range`/`ETag` и атомарной записью) и локальных офлайн-плейлистов HLS `.m3u8` (сегменты + AES-ключи + субтитры без перекодирования).
  - **Smart Auto-Download** следующих `1–5` серий по Wi-Fi + автоудаление просмотренных.
  - **Умные пуши строго по выбранной студии** (`SmartNotifyWorker`) с кнопками **«Смотреть»** и **«Скачать»**.
- **Сеть и модульность:**
  - Единый `OkHttpClient` (API, расширения, Coil 3, загрузчик) с **DNS-over-HTTPS** (Cloudflare / Quad9 / AdGuard / свой URL), **SOCKS5/HTTP прокси с авторизацией и Split-Routing** и диагностикой зеркал.
  - Два флейвора: **`full`** (GitHub Releases — пользовательские расширения Aniyomi с проверкой SHA-256 и встроенными настройками источников + автоапдейтер) и **`store`** (F-Droid / RuStore — без динамической загрузки кода).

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
| `:core:database` | Offline-first Room v3 (9 таблиц: `anime_cache`, `anime_fts` unicode61, `library_entry`, `episode_progress`, `source_mapping`, `sync_queue`, `download_task`, `user_collection`, `collection_anime_cross_ref`) |
| `:core:network` | Единый `OkHttpClient`, DoH, `DynamicProxySelector` (Split-Routing), `MirrorConfigManager`, Coil 3 |
| `:core:designsystem` | OLED-тема, `DynamicPosterTheme`, логотип и M3-компоненты |
| `:core:player` | `MpvPlayerEngine` (`libmpv`), `Anime4kShaderManager`, `PlayerMediaSessionController`, `WatchTogetherClient` |
| `:provider:api` | Контракт `AnimeProvider`, `ExtensionManager`, `SourceTitleMatcher`, `VoiceoverExtractor` |
| `:provider:aniliberty` | Клиент открытого API AniLiberty (каталог, расписание, HLS, таймкоды OP/ED) |
| `:provider:aniyomi-bridge` | *(Только `full`)* Хост-шим `eu.kanade.tachiyomi.*` (v14–v16 + RxJava1 + Cloudflare WebView) + `PathClassLoader` + проверка SHA-256 |
| `:data:catalog` | Гибридный `CatalogRepository` (Shikimori GraphQL + AniLiberty + AniList + Room-кэш) |
| `:data:skip` | `SkipRepository` + `AniSkipClient` (OP/ED/Recap) |
| `:data:tracker` | `ShikimoriClient`, `AniListTrackerClient`, `MalTrackerClient`, `MultiTrackerSyncCoordinator`, `MalXmlExporter`, `BbCodeParser`, `AnixartImporter`, `BackupManager` |
| `:data:download` | `DownloadEpisodeWorker` (атомарный HLS/MP4 загрузчик), `DownloadRepository`, `SmartNotifyWorker` |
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

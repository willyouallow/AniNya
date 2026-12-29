<div align="center">

<img src="docs/assets/logo.svg" width="104" height="104" alt="AniNya Logo" />

# AniNya

**Современный open-source Android-клиент для просмотра и трекинга аниме**  
OLED-интерфейс на **Jetpack Compose (Material 3)** • нативный плеер **`libmpv`** + шейдеры **Anime4K v4** • синхронизация **Shikimori / AniList / MyAnimeList**

[![Release](https://img.shields.io/github/v/release/willyouallow/AniNya?include_prereleases&style=flat-square&color=A78BFA&label=Release)](https://github.com/willyouallow/AniNya/releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![License](https://img.shields.io/badge/License-GPLv3-blue?style=flat-square)](LICENSE)

[Скачать APK](https://github.com/willyouallow/AniNya/releases) • [Скриншоты](#скриншоты) • [Возможности](#возможности) • [Расширения](#озвучки-и-расширения) • [Установка](#установка)

</div>

---

## Скриншоты

<div align="center">
<table>
  <tr>
    <td align="center" width="25%">
      <img src="docs/screenshots/home.jpg" alt="Главная" /><br />
      <sub><b>Главная и расписание</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/catalog.jpg" alt="Каталог Shikimori" /><br />
      <sub><b>Каталог 25 000+ аниме</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/episodes.jpg" alt="Серии и анти-спойлер" /><br />
      <sub><b>Серии, превью и офлайн</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/swiper.jpg" alt="Свайпер настроения" /><br />
      <sub><b>Свайпер «Что посмотреть?»</b></sub>
    </td>
  </tr>
</table>
</div>

---

## Возможности

### Плеер `libmpv` + Anime4K
- **Нативный `libmpv`** с аппаратным декодированием, переключением аудиодорожек, внешними субтитрами (`.ass`/`.srt`/`.vtt`) и режимами масштаба (*Fit / Fill / Stretch / 16:9*).
- **7 встроенных шейдеров Anime4K v4** — апскейл и очистка картинки в реальном времени прямо на телефоне.
- **Автопропуск OP / ED** (`AniSkip` + встроенные таймкоды) с цветными маркерами на таймлайне.
- **Кинотеатр вдвоём (Watch Together)** — синхронный просмотр с друзьями по секретному приглашению, с мини-чатом и реакциями поверх видео.
- **Удобства:** жесты яркости/громкости/перемотки, удержание `2x`, «−5 сек + субтитры», таймер сна, PiP, чистый скриншот кадра напрямую из `libmpv`.

### Каталог и умные инструменты
- **Гибридная база 25 000+ аниме** — **Shikimori GraphQL** + **AniLiberty** + панорамные баннеры **AniList** с динамической OLED-темой под постер.
- **Свайпер «Что посмотреть?»** — подбор тайтла по настроению (8 пресетов): свайп вправо сразу добавляет в «В планах».
- **Поиск по скриншоту (`trace.moe`)** — найди аниме, серию и таймкод по кадру или через системное *«Поделиться → AniNya»*.
- **Карточка без спойлеров:** режим **«Анти-спойлер»**, персонажи и японские сэйю, хронология, таймер выхода новой серии и живые комментарии Shikimori.

### Списки, трекеры и офлайн
- **Мульти-трекер 2-Way Sync:** **Shikimori**, **AniList** и **MyAnimeList (PKCE)** — вход в 2 клика, авто-скробблинг серий, пользовательские коллекции с эмодзи и экспорт/импорт **MAL XML** / **Anixart JSON** / `.anibackup.json.gz`.
- **Профиль и «Аниме-паспорт»** — статистика просмотров, архетип зрителя и генератор 9:16 карточки для Telegram/Stories.
- **Офлайн-загрузки** MP4/MKV и HLS (`.m3u8` + субтитры) с авто-докачкой следующих серий по Wi-Fi и уведомлениями о новых сериях строго по любимой студии.

### Сеть без костылей
- **DNS-over-HTTPS** (Cloudflare / Quad9 / AdGuard / свой URL), **SOCKS5 / HTTP прокси** с **Split-Routing** (проксируются только метаданные, видео идёт напрямую) и автоподбор зеркал.

---

## Озвучки и расширения

По умолчанию работает встроенный открытый источник **AniLiberty**. В `full`-сборке поддерживаются сторонние **Aniyomi-совместимые расширения**:
- Пользователь сам подключает нужный репозиторий (`index.min.json` или `aniyomi://add-repo?url=...`) и подтверждает **SHA-256** подпись каждого APK.
- Все найденные озвучки объединяются на карточке в один список с приоритетом любимой студии, а серии внешних источников автоматически получают превью, названия и длительность.

> Приложение **не содержит** встроенных ссылок на сторонние репозитории расширений.

---

## Установка

Скачай актуальный APK в разделе [**Releases**](https://github.com/willyouallow/AniNya/releases) (для большинства современных телефонов — **`arm64-v8a`**):

| Сборка | Для чего |
| :--- | :--- |
| **`AniNya-full-...`** | Полная версия: поддержка пользовательских расширений Aniyomi + встроенная проверка обновлений с GitHub |
| **`AniNya-store-...`** | Облегчённая сборка без динамической загрузки кода (для каталогов вроде F-Droid / RuStore) |

*Требуется Android 8.0+ (API 26). Полная поддержка страниц памяти 16 KB (Android 15/16).*

---

<details>
<summary><b>🛠 Для разработчиков: архитектура, сборка и тесты</b></summary>

### Стек и модули
Многомодульный проект использует Kotlin 2.4, Jetpack Compose, Hilt, Room 2.8 со схемой версии 7 и FTS4, OkHttp, Coil 3, `libmpv` и WorkManager.

- `:app` — навигация, `full`/`store` флейворы, ABI splits, R8, автоапдейтер
- `:core:*` — `common`, `model`, `datastore`, `database`, `network`, `designsystem`, `player`
- `:provider:*` — `api`, `aniliberty`, `aniyomi-bridge` *(только `full`)*
- `:data:*` — `catalog`, `skip`, `tracker`, `download`
- `:feature:*` — `home`, `catalog`, `details`, `player`, `library`, `downloads`, `extensions`

### Локальная сборка (JDK 21)

```bash
# Отладочные сборки
./gradlew assembleFullDebug
./gradlew assembleStoreDebug

# Релизная R8-сборка
./gradlew assembleFullRelease \
  -PaninyaGithubRepo="willyouallow/AniNya" \
  -PaninyaKeystorePath="/path/to/release.jks" \
  -PaninyaKeystorePassword="..." \
  -PaninyaKeyAlias="..." \
  -PaninyaKeyPassword="..."

# Все 12 наборов unit-тестов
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
  :feature:home:testDebugUnitTest \
  :feature:player:testDebugUnitTest \
  :app:testFullDebugUnitTest

python3 scripts/check_database.py
python3 scripts/check_strings.py
python3 -B scripts/test_verification.py
python3 scripts/check_apks.py --variant debug
./gradlew :app:lintFullDebug :app:lintStoreDebug
./gradlew -PisolatedTestApp=true -PdevAbi=arm64-v8a \
  :core:database:connectedDebugAndroidTest :core:datastore:connectedDebugAndroidTest \
  :data:tracker:connectedDebugAndroidTest :app:connectedFullDebugAndroidTest
```

Изменения рабочей версии и состояние проверок собраны в [плане работ](docs/ROADMAP.md). [Проверка на тестовом устройстве](docs/TESTING.md) описывает запуск обеих сборок и интерпретацию замеров.

Автопубликация релизов настроена в [`.github/workflows/release.yml`](.github/workflows/release.yml) по тегу `v*.*.*` (требуются GitHub Actions secrets `ANINYA_KEYSTORE_BASE64`, `ANINYA_KEYSTORE_PASSWORD`, `ANINYA_KEY_ALIAS`, `ANINYA_KEY_PASSWORD`; опционально OAuth IDs для трекеров).

</details>

---

## Отказ от ответственности

**AniNya** — открытый клиент и видеоплеер. Авторы проекта **не размещают, не хранят и не распространяют** медиаконтент и не аффилированы со сторонними сервисами или расширениями. Пользователь самостоятельно отвечает за подключаемые источники и соблюдение законодательства своей страны.

## Лицензия

Распространяется под лицензией **GNU GPL v3.0** — см. [LICENSE](LICENSE).  
Шейдеры **Anime4K v4** распространяются по лицензии **MIT** (`core/player/src/main/assets/shaders/LICENSE-Anime4K.txt`).

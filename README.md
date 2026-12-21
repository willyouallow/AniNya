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

### Плеер `libmpv` Pro + Anime4K + Cast
- **Нативный `libmpv`** с аппаратным декодированием, переключением аудиодорожек, **двойными субтитрами**, главами MKV, покадровым шагом (`<|`/`|>`) и открытием **локальных видеофайлов** через системное *«Открыть с помощью → AniNya»*.
- **Player Pro-панель:** усиление звука до **200%**, ночной режим (`dynaudnorm`), **Deband**, Color EQ (яркость/контраст/насыщенность/гамма), сдвиг субтитров и аудио (`±мс`), масштаб субтитров, фоновое аудио и **сохранение пресета под конкретное аниме**.
- **7 встроенных шейдеров Anime4K v4** — апскейл и очистка картинки в реальном времени прямо на телефоне.
- **Автопропуск OP / ED** (`AniSkip` + главы MKV + кнопка `+85с`) с цветными маркерами на таймлайне.
- **Трансляция на ТВ (Web-Cast & DLNA)** — встроенный локальный LAN-сервер с проксированием заголовков позволяет вывести видео на любой Smart TV или браузер в одной Wi-Fi сети.
- **Кинотеатр вдвоём (Watch Together v2)** — синхронный просмотр по коду комнаты `NYA-XXXX` с **AES-256-GCM E2E-шифрованием**, режимом «управляет только хост», мини-чатом и реакциями.
- **Удобства:** жесты яркости/громкости/перемотки, удержание `2x`, «−5 сек + субтитры», таймер сна, PiP, чистый скриншот кадра напрямую из `libmpv`.

### Каталог, карточка и приватность
- **Гибридная база 25 000+ аниме** — **Shikimori GraphQL** + **AniLiberty** + баннеры **AniList** + теги **филлеров и рекапов (Jikan)** с переключателем *«Скрыть филлеры»*.
- **Длинные тайтлы без боли:** диапазоны серий (`1–50`, `51–100`) и быстрый переход к номеру серии.
- **Кликабельные студии и сэйю** — мгновенная фильмография студии или актёра озвучки прямо на карточке.
- **Свайпер «Что посмотреть?»** и **поиск по скриншоту (`trace.moe`)** с переходом прямо на найденный таймкод в плеере.
- **Дизайн и адаптивность:** 5 цветовых палитр (*Лаванда / Сакура / Catppuccin / Nord / Багрянец*), режим **True `#000000` AMOLED**, динамическая тема под постер, **виджет на рабочий стол** и адаптивный **`NavigationRail`** для планшетов и складных экранов.
- **Приватность:** режим **Инкогнито** (не пишет историю и не скробблит), **App Lock** (PIN/биометрия) и скрытие в «Недавних» (`FLAG_SECURE`).

### Списки, трекеры и офлайн
- **Мульти-трекер 2-Way Sync:** **Shikimori**, **AniList** и **MyAnimeList (PKCE)** — вход в 1 клик, личные заметки и счётчик пересмотров, пользовательские коллекции с эмодзи и экспорт/импорт **MAL XML** / **Anixart JSON** / `.anibackup.json.gz` / **WebDAV**.
- **Профиль и «Аниме-паспорт»** — статистика просмотров, архетип зрителя и генератор 9:16 карточки для Telegram/Stories.
- **Офлайн-загрузки** MP4/MKV и HLS (`.m3u8` + отдельные аудиодорожки + субтитры) с выбором качества, ограниченной очередью, авто-докачкой по Wi-Fi и уведомлениями о новых сериях по любимой студии.

### Сеть без костылей
- **DNS-over-HTTPS** (Cloudflare / Quad9 / AdGuard / свой HTTPS URL), **SOCKS5 / HTTP прокси** с **Split-Routing** (проксируются только метаданные, видео идёт напрямую) и автоподбор зеркал.

---

## Озвучки и расширения

По умолчанию работает встроенный открытый источник **AniLiberty**. В `full`-сборке поддерживаются сторонние **Aniyomi-совместимые расширения** (включая `extensions-lib:16`):
- Пользователь сам подключает нужный HTTPS-репозиторий (`index.min.json` или `aniyomi://add-repo?url=...`) и подтверждает **SHA-256** подпись каждого APK.
- Встроен **прямой «Обзор источника»** (Популярное / Новинки / Поиск) для любого подключённого расширения.
- Все найденные озвучки объединяются на карточке в один список с приоритетом любимой студии, а серии внешних источников автоматически получают превью, названия и теги филлеров.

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
Multi-module Clean Architecture (Kotlin 2.4, Jetpack Compose, Hilt, Room v4 + FTS4, OkHttp, Coil 3, `libmpv`, WorkManager):

- `:app` — навигация, `NavigationRail`, виджет, `full`/`store` флейворы, ABI splits, R8, автоапдейтер v2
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

# Все наборы unit-тестов (13 сьютов)
./gradlew testDebugUnitTest :app:testFullDebugUnitTest
```

Автопубликация релизов настроена в [`.github/workflows/release.yml`](.github/workflows/release.yml) по тегу `v*.*.*` (требуются GitHub Actions secrets для подписи и OAuth).

</details>

---

## Отказ от ответственности

**AniNya** — открытый клиент и видеоплеер. Авторы проекта **не размещают, не хранят и не распространяют** медиаконтент и не аффилированы со сторонними сервисами или расширениями. Пользователь самостоятельно отвечает за подключаемые источники и соблюдение законодательства своей страны.

## Лицензия

Распространяется под лицензией **GNU GPL v3.0** — см. [LICENSE](LICENSE).  
Шейдеры **Anime4K v4** распространяются по лицензии **MIT** (`core/player/src/main/assets/shaders/LICENSE-Anime4K.txt`).

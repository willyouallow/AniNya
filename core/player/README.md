# `:core:player`

Движок воспроизведения видео **AniNya** поверх нативного **`libmpv`** (`io.github.secozzi:mpv-android-lib`):

- `PlayerEngine` / `PlayerState` — чистая абстракция поверх плеера с реактивным `StateFlow` (позиция, длительность, дорожки аудио/субтитров, внешние субтитры, масштаб видео `VideoAspectMode`, чистый скриншот `captureScreenshot`, масштаб/задержка субтитров, пресет Anime4K, разрешение кадра для PiP).
- `MpvPlayerEngine` — конфигурация `libmpv` (`hwdec=auto-safe`, `vo=gpu` при создании `Surface`, кэш 64 MiB, проброс HTTP-заголовков, выбор аудио/ASS/внешних субтитров `sub-add`, режимы `panscan`/`keepaspect`/`video-aspect-override`, `screenshot-to-file`, переключение GLSL-шейдеров на лету и авто-фоллбэк при ошибках GPU).
- `Anime4kShaderManager` — распаковка и сборка цепочек официальных GLSL-шейдеров **Anime4K v4** (MIT, `assets/shaders/`) для пресетов `OFF`, `FAST`, `BALANCED` (Mode A) и `HIGH` (Mode A+A).
- `PlayerMediaSessionController` — интеграция с системной `MediaSession`, `AudioFocusRequest` и автопауза при отключении наушников (`ACTION_AUDIO_BECOMING_NOISY`).
- `ExternalPlayerLauncher` — запуск потока во внешнем плеере (MPV / VLC / MX Player) с пробросом `headers`, названия и позиции.
- `AniNyaMpvSurface` — Jetpack Compose обёртка (`AndroidView` вокруг `BaseMPVView`).
- `WatchTogetherClient` — клиент совместного просмотра (**SyncPlay**) поверх HTTPS NDJSON-стриминга (`ntfy.sh`) без своего бэкенда: комнаты `NYA-XXXX`, ссылки `aninya://room/<CODE>?animeId=...&ep=...`, автокоррекция рассинхрона (>1.8 сек), эмодзи-реакции и мини-чат.
- **Нативные зависимости (100% 16 KB page-size):** `libmpv.so` / `libplayer.so` динамически линкуются с 16 КБ-выровненными библиотеками FFmpeg (`libavcodec.so`, `libavformat.so`, `libavutil.so` и др.) из `com.github.jmir1:ffmpeg-kit`; устаревшие 4 КБ JNI-обёртки `libffmpegkit.so` и `libffmpegkit_abidetect.so` исключены из упаковки APK в `:app` (`packaging.jniLibs.excludes`), а для `libc++_shared.so` задан `pickFirsts`.

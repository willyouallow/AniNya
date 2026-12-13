# `:core:player`

Движок воспроизведения видео **AniNya** поверх нативного **`libmpv`** (`io.github.secozzi:mpv-android-lib`):

- `PlayerEngine` / `PlayerState` — чистая абстракция поверх плеера с реактивным `StateFlow`.
- `MpvPlayerEngine` — конфигурация `libmpv` (`hwdec=auto-safe`, `vo=gpu`, кэш 64 MiB, проброс HTTP-заголовков, раздельных аудиодорожек и ASS-субтитров).
- `AniNyaMpvSurface` — Jetpack Compose обёртка (`AndroidView` вокруг `BaseMPVView`).
- **Нативные зависимости:** `libmpv.so` / `libplayer.so` динамически линкуются с библиотеками FFmpeg (`libavcodec.so`, `libavformat.so`, `libavutil.so` и др.), поэтому модуль подключает `com.github.jmir1:ffmpeg-kit` и `com.arthenica:smart-exception-java` (в `:app` добавлен `pickFirsts` для `libc++_shared.so`).


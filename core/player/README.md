# `:core:player`

Движок воспроизведения видео **AniNya** поверх нативного **`libmpv`** (`io.github.secozzi:mpv-android-lib`):

- `PlayerEngine` / `PlayerState` — чистая абстракция поверх плеера с реактивным `StateFlow`.
- `MpvPlayerEngine` — конфигурация `libmpv` (`hwdec=auto-safe`, `vo=gpu`, кэш 64 MiB, проброс HTTP-заголовков, раздельных аудиодорожек и ASS-субтитров).
- `AniNyaMpvSurface` — Jetpack Compose обёртка (`AndroidView` вокруг `BaseMPVView`).

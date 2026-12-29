# `:core:model`

Чистые сериализуемые доменные модели AniNya, разделяемые между всеми модулями (`data`, `provider`, `feature`, `app`, будущий `app-tv`):

- `AnimeModels.kt` — `Anime`, `Episode`, `VoiceoverOption`, `VideoStream`, `MediaTrack`.
- `LibraryModels.kt` — `WatchStatus`, `LibraryEntry`, `EpisodeProgress`, `DownloadStatus`.
- `NetworkModels.kt` — `DohProvider`, `ProxyConfig` (включая Split-Routing), `MirrorConfig`, `NetworkSettings`, `MirrorProbeResult`.
- `UserPreferences.kt` — `UserPreferences`, `Anime4kPreset`, дефолтный приоритет студий озвучки.
- EpisodeNumber сохраняет целочисленные номера обычных серий. Для специальных выпусков используйте episodeKey, episodeOrder и episodeLabel при чтении, сортировке и отображении. Отрицательный внутренний ID нельзя отправлять в трекеры.

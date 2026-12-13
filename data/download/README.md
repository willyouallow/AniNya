# `:data:download`

Офлайн-загрузка серий и умные уведомления «строго по моей студии» **AniNya**:

- `DownloadEpisodeWorker` (`@HiltWorker`, `ForegroundService` `DATA_SYNC`) — скачивание прямых MP4/MKV с HTTP `Range`-докачкой и HLS (`.m3u8`) сегментов через единый `OkHttpClient` (DoH + Split-Routing прокси) с последующим быстрым ремуксом без перекодирования (`-c copy`) через **`ffmpeg-kit`** в `.mkv` (включая внешние субтитры/аудио).
- `HlsPlaylistParser` — разбор Master/Media `.m3u8` плейлистов с разрешением относительных URL и `#EXT-X-MAP`.
- `DownloadRepository` — очередь загрузок, пауза/возобновление, удаление, локальный офлайн-фоллбэк для авиарежима и **Smart Auto-Download** (фоновая подкачка следующих `1–5` серий по Wi-Fi + автоудаление просмотренных).
- `SmartNotifyWorker` + `SmartNotifyScheduler` — периодическая проверка онгоингов из `WATCHING` строго по выбранной студии с отправкой Rich Notification (постер + действия **«Смотреть»** и **«Скачать»**).

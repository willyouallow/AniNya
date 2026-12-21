# `:data:download`

Офлайн-загрузка серий и умные уведомления «строго по моей студии» **AniNya**:

- `DownloadEpisodeWorker` (`@HiltWorker`, `ForegroundService` `DATA_SYNC`, 100% 16 KB page-size safe) — скачивание прямых MP4/MKV с HTTP `Range`-докачкой и HLS (`.m3u8`) сегментов через единый `OkHttpClient` (DoH + Split-Routing прокси): нешифрованный MPEG-TS собирается в единый `.ts` без перекодирования, а fMP4 / AES-128 сохраняется как автономный локальный офлайн-пакет (`playlist.m3u8` + ключи + сегменты + sidecar субтитры/аудио) для нативного воспроизведения в `libmpv`.
- `HlsPlaylistParser` — разбор Master/Media `.m3u8` плейлистов с разрешением относительных URL, `#EXT-X-MAP`, `#EXT-X-KEY` и переписыванием в локальный офлайн-плейлист (`rewriteForOffline`).
- `DownloadRepository` — независимые unique-задачи WorkManager с лимитом 2 параллельных потока (`Semaphore(2)`), пауза/возобновление, безопасное удаление по границам имени студии, **Менеджер хранилища** (разбивка по тайтлам, очистка просмотренных), экспорт видео в `Movies/AniNya` через MediaStore и **Smart Auto-Download**.
- `SmartNotifyWorker` + `SmartNotifyScheduler` — периодическая проверка онгоингов из `WATCHING` строго по выбранной студии с отправкой Rich Notification (постер + действия **«Смотреть»** и **«Скачать»**).

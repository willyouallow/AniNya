# `:core:network`

Единое сетевое ядро AniNya с защитой от блокировок в РФ:

- `DynamicDns` — DNS-over-HTTPS (Cloudflare, Quad9, AdGuard, Custom) с откатом к системному DNS.
- `DynamicProxySelector` — HTTP/SOCKS5-прокси с поддержкой **Split-Routing** (проксируются только заблокированные домены каталога, а тяжёлые видеопотоки идут напрямую).
- `MirrorConfigManager` — управление зеркалами (`aniliberty.top`, `shikimori.io`, `shikimori.rip`, `graphql.anilist.co`), загрузка удалённого JSON-манифеста и параллельная проверка доступности.
- `NetworkModule` — единый `OkHttpClient` для API, будущих Aniyomi-расширений и **Coil 3 `ImageLoader`** (постеры тоже идут через DoH/прокси).
- Первый HTTP-запрос ждёт чтения настроек на потоке ввода-вывода. Тайм-аут и ошибка сохранения конфигурации возвращаются вызывающему коду.

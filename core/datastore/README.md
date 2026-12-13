# `:core:datastore`

Слой хранения настроек и секретов AniNya:

- `SettingsRepository` — реактивное хранилище (`DataStore Preferences`) сетевых параметров (DoH, SOCKS5/HTTP-прокси со Split-Routing, зеркала) и пользовательских предпочтений (OLED, динамическая тема, приоритет студий, Anime4K, автозагрузки).
- `SecureTokenStore` — шифрованное хранилище OAuth-токенов и паролей WebDAV поверх `AndroidKeyStore` (AES-256-GCM).

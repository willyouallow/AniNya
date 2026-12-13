package com.aninya.data.tracker

/**
 * Конфигурация встроенных OAuth-ключей Shikimori, подставляемых на этапе сборки
 * (из `local.properties` или GitHub Actions Secrets — без хранения секретов в Git).
 */
data class ShikimoriOAuthConfig(
    val defaultClientId: String = "",
    val defaultClientSecret: String = "",
) {
    val isConfigured: Boolean
        get() = defaultClientId.isNotBlank() && defaultClientSecret.isNotBlank()
}

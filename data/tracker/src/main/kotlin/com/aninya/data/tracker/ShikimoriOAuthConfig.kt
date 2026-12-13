package com.aninya.data.tracker

/**
 * Конфигурация встроенных OAuth-ключей трекеров, подставляемых на этапе сборки
 * (из `local.properties` или GitHub Actions Secrets — без хранения секретов в Git).
 */
data class ShikimoriOAuthConfig(
    val defaultClientId: String = "",
    val defaultClientSecret: String = "",
) {
    val isConfigured: Boolean
        get() = defaultClientId.isNotBlank() && defaultClientSecret.isNotBlank()
}

data class AniListOAuthConfig(
    val defaultClientId: String = "",
) {
    val isConfigured: Boolean
        get() = defaultClientId.isNotBlank()
}

data class MalOAuthConfig(
    val defaultClientId: String = "",
) {
    val isConfigured: Boolean
        get() = defaultClientId.isNotBlank()
}

package com.aninya.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class DohProvider(val displayName: String, val dohUrl: String?, val bootstrapIps: List<String>) {
    SYSTEM("Системный DNS", null, emptyList()),
    CLOUDFLARE("Cloudflare (1.1.1.1)", "https://cloudflare-dns.com/dns-query", listOf("1.1.1.1", "1.0.0.1")),
    QUAD9("Quad9 (9.9.9.9)", "https://dns.quad9.net/dns-query", listOf("9.9.9.9", "149.112.112.112")),
    ADGUARD("AdGuard DNS", "https://dns.adguard-dns.com/dns-query", listOf("94.140.14.14", "94.140.15.15")),
    CUSTOM("Свой DoH URL", null, emptyList()),
}

@Serializable
enum class ProxyType {
    DIRECT,
    HTTP,
    SOCKS5,
}

@Serializable
data class ProxyConfig(
    val type: ProxyType = ProxyType.DIRECT,
    val host: String = "",
    val port: Int = 1080,
    val username: String = "",
    val password: String = "",
    val splitRoutingEnabled: Boolean = true,
    val proxiedDomains: List<String> = DEFAULT_PROXIED_DOMAINS,
) {
    val isActive: Boolean
        get() = type != ProxyType.DIRECT && host.isNotBlank() && port in 1..65535

    companion object {
        val DEFAULT_PROXIED_DOMAINS = listOf(
            "shikimori.one",
            "shikimori.io",
            "shikimori.rip",
            "shiki.one",
            "myanimelist.net",
            "nyaa.si",
        )
    }
}

@Serializable
data class MirrorConfig(
    val anilibertyBaseUrl: String = "https://aniliberty.top/api/v1",
    val shikimoriBaseUrl: String = "https://shikimori.io",
    val shikimoriMirrors: List<String> = listOf("https://shikimori.io", "https://shikimori.rip", "https://shikimori.one"),
    val anilistGraphQlUrl: String = "https://graphql.anilist.co",
    val remoteConfigUrl: String = "",
    val updatedAt: Long = 0L,
)

@Serializable
data class NetworkSettings(
    val dohProvider: DohProvider = DohProvider.CLOUDFLARE,
    val customDohUrl: String = "",
    val proxy: ProxyConfig = ProxyConfig(),
    val mirrors: MirrorConfig = MirrorConfig(),
)

data class MirrorProbeResult(
    val name: String,
    val url: String,
    val reachable: Boolean,
    val latencyMs: Long? = null,
    val statusCode: Int? = null,
    val error: String? = null,
)

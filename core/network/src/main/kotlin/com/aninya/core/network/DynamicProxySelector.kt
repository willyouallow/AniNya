package com.aninya.core.network

import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.ProxyType
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Прокси-селектор с поддержкой HTTP/SOCKS5 и режима Split-Routing:
 * позволяет направлять через прокси только заблокированные домены (Shikimori, MAL и др.),
 * оставляя тяжёлые видеопотоки напрямую для максимальной скорости.
 */
@Singleton
class DynamicProxySelector @Inject constructor() : ProxySelector() {

    private val currentConfig = AtomicReference(ProxyConfig())

    fun update(config: ProxyConfig) {
        currentConfig.set(config)
    }

    fun current(): ProxyConfig = currentConfig.get()

    internal fun shouldProxyHost(host: String?, config: ProxyConfig): Boolean {
        if (!config.isActive || host.isNullOrBlank()) return false
        if (!config.splitRoutingEnabled) return true

        val normalizedHost = host.lowercase().trimEnd('.')
        return config.proxiedDomains.any { rule ->
            val cleanRule = rule.lowercase().trim().trimStart('.')
            cleanRule.isNotEmpty() && (normalizedHost == cleanRule || normalizedHost.endsWith(".$cleanRule"))
        }
    }

    override fun select(uri: URI?): List<Proxy> {
        val config = currentConfig.get()
        if (!shouldProxyHost(uri?.host, config)) {
            return listOf(Proxy.NO_PROXY)
        }
        val javaProxyType = when (config.type) {
            ProxyType.HTTP -> Proxy.Type.HTTP
            ProxyType.SOCKS5 -> Proxy.Type.SOCKS
            ProxyType.DIRECT -> return listOf(Proxy.NO_PROXY)
        }
        val address = InetSocketAddress.createUnresolved(config.host.trim(), config.port)
        return listOf(Proxy(javaProxyType, address))
    }

    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
        // Ошибки подключения обрабатываются на уровне MirrorConfigManager и AppError.
    }
}

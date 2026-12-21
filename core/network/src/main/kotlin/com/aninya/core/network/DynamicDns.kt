package com.aninya.core.network

import com.aninya.core.model.DohProvider
import com.aninya.core.model.NetworkSettings
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Динамический DNS-резолвер с поддержкой DNS-over-HTTPS (Cloudflare / Quad9 / AdGuard / Custom)
 * и автоматическим откатом к системному DNS при сбое DoH.
 */
@Singleton
class DynamicDns @Inject constructor(
    private val dynamicProxySelector: DynamicProxySelector,
) : Dns {

    private val bootstrapClient = OkHttpClient.Builder()
        .proxySelector(dynamicProxySelector)
        .proxyAuthenticator(
            Authenticator { _, response ->
                val cfg = dynamicProxySelector.current()
                if (!cfg.isActive || cfg.username.isBlank()) return@Authenticator null
                if (response.request.header("Proxy-Authorization") != null) return@Authenticator null
                response.request.newBuilder()
                    .header("Proxy-Authorization", Credentials.basic(cfg.username, cfg.password, Charsets.UTF_8))
                    .build()
            },
        )
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build()

    private val activeDoh = AtomicReference<Dns>(Dns.SYSTEM)

    fun update(settings: NetworkSettings) {
        bootstrapClient.connectionPool.evictAll()
        val provider = settings.dohProvider
        if (provider == DohProvider.SYSTEM) {
            activeDoh.set(Dns.SYSTEM)
            return
        }

        val rawUrl = when (provider) {
            DohProvider.CUSTOM -> settings.customDohUrl.trim()
            else -> provider.dohUrl.orEmpty()
        }
        val parsedUrl = rawUrl.toHttpUrlOrNull()
        if (parsedUrl == null || !parsedUrl.isHttps) {
            activeDoh.set(Dns.SYSTEM)
            return
        }

        val builder = DnsOverHttps.Builder()
            .client(bootstrapClient)
            .url(parsedUrl)
            .includeIPv6(true)

        if (provider.bootstrapIps.isNotEmpty()) {
            val bootstrapAddresses = provider.bootstrapIps.mapNotNull { ip ->
                runCatching { InetAddress.getByName(ip) }.getOrNull()
            }
            if (bootstrapAddresses.isNotEmpty()) {
                builder.bootstrapDnsHosts(bootstrapAddresses)
            }
        }
        activeDoh.set(builder.build())
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val delegate = activeDoh.get()
        return try {
            delegate.lookup(hostname)
        } catch (uhe: java.net.UnknownHostException) {
            // Если DoH-сервер сам ответил NXDOMAIN (cause == null), не сливаем запрос в DNS провайдера.
            // Фоллбэк к Dns.SYSTEM делаем только при транспортной ошибке DoH (таймаут/обрыв/SSL).
            val isTransportFailure = uhe.cause != null || uhe.suppressed.isNotEmpty()
            if (delegate !== Dns.SYSTEM && isTransportFailure) {
                Dns.SYSTEM.lookup(hostname)
            } else {
                throw uhe
            }
        } catch (_: Exception) {
            if (delegate !== Dns.SYSTEM) Dns.SYSTEM.lookup(hostname) else throw java.net.UnknownHostException(hostname)
        }
    }
}

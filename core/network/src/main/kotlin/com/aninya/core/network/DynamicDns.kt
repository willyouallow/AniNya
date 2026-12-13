package com.aninya.core.network

import com.aninya.core.model.DohProvider
import com.aninya.core.model.NetworkSettings
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Динамический DNS-резолвер с поддержкой DNS-over-HTTPS (Cloudflare / Quad9 / AdGuard / Custom)
 * и автоматическим откатом к системному DNS при сбое DoH.
 */
@Singleton
class DynamicDns @Inject constructor() : Dns {

    private val bootstrapClient = OkHttpClient.Builder().build()
    private val activeDoh = AtomicReference<Dns>(Dns.SYSTEM)

    fun update(settings: NetworkSettings) {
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
        if (parsedUrl == null) {
            activeDoh.set(Dns.SYSTEM)
            return
        }

        val builder = DnsOverHttps.Builder()
            .client(bootstrapClient)
            .url(parsedUrl)
            .includeIPv6(false)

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
        } catch (_: Exception) {
            if (delegate !== Dns.SYSTEM) Dns.SYSTEM.lookup(hostname) else throw java.net.UnknownHostException(hostname)
        }
    }
}

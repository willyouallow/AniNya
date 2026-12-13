package com.aninya.core.network

import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.ProxyType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Proxy
import java.net.URI

class DynamicProxySelectorTest {

    private val selector = DynamicProxySelector()

    @Test
    fun `split routing proxies blocked domains and bypasses video CDNs`() {
        val config = ProxyConfig(
            type = ProxyType.SOCKS5,
            host = "127.0.0.1",
            port = 1080,
            splitRoutingEnabled = true,
            proxiedDomains = listOf("shikimori.io", "myanimelist.net"),
        )
        selector.update(config)

        assertTrue(selector.shouldProxyHost("shikimori.io", config))
        assertTrue(selector.shouldProxyHost("cdn.shikimori.io", config))
        assertFalse(selector.shouldProxyHost("aniliberty.top", config))
        assertFalse(selector.shouldProxyHost("cache.anilibria.tv", config))

        val shikiProxies = selector.select(URI.create("https://shikimori.io/api/animes"))
        assertEquals(Proxy.Type.SOCKS, shikiProxies.first().type())

        val cdnProxies = selector.select(URI.create("https://aniliberty.top/api/v1/anime/releases"))
        assertEquals(Proxy.NO_PROXY, cdnProxies.first())
    }

    @Test
    fun `full routing proxies all domains when split routing disabled`() {
        val config = ProxyConfig(
            type = ProxyType.HTTP,
            host = "127.0.0.1",
            port = 8080,
            splitRoutingEnabled = false,
        )
        selector.update(config)

        val proxies = selector.select(URI.create("https://aniliberty.top/api/v1"))
        assertEquals(Proxy.Type.HTTP, proxies.first().type())
    }
}

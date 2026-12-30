package com.nuvio.app.core.network

import com.brafit.tailnet.HOST
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DesktopTailnetTest {
    private val origin = "https://$HOST:9445"
    private val cdn = "https://cdn.example/video?sig=a%2Bb"
    private val systemProxy = InetSocketAddress("127.0.0.1", 3128)
    private fun route(direct: Boolean) = DesktopTailnet(
        Path.of("missing-helper"), Path.of("unused"), { direct },
        system = ProxySelector.of(systemProxy),
    )

    @Test
    fun onlyTheHttpsAddonUsesThePrivateRoute() {
        val offline = route(false)
        for (other in listOf(cdn, origin.replace("https:", "http:"), origin.replace("9445", "9446"))) {
            assertEquals(systemProxy, offline.select(URI(other)).single().address())
        }
        assertEquals(Proxy.NO_PROXY, route(true).select(URI(origin)).single())
        assertFailsWith<IOException> { offline.select(URI(origin)) }
    }

    @Test
    fun onlyOfficialLoginLinksAreAccepted() {
        assertNotNull(loginUri("https://login.tailscale.com/a/test"))
        for (bad in listOf(
            "http://login.tailscale.com/a", "https://login.tailscale.com.evil.example/a",
            "https://login.tailscale.com@evil.example/a", "https://login.tailscale.com/a\n",
        )) assertNull(loginUri(bad))
    }

    @Test
    fun playerFollowsOnlyPrivateHopsAndNeverDownloadsTheVideo() {
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request.url.toString())
            assertEquals("bytes=0-0", request.header("Range"))
            assertNull(request.header("Proxy-Authorization"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(302).message("Found").body("".toResponseBody())
                .header("Location", if (requests.size == 1) "/next" else cdn).build()
        }.build()
        val link = "$origin/play"
        assertEquals(link, route(true).playbackUrl(link, emptyMap(), client))
        assertEquals(cdn, route(false).playbackUrl(cdn, emptyMap(), client))
        assertEquals(cdn, route(false).playbackUrl(link, mapOf("Proxy-Authorization" to "test"), client))
        assertEquals(listOf(link, "$origin/next"), requests)
    }

    @Test
    fun playerRejectsLoopsDowngradesAndVideoBodies() {
        for (destination in listOf("$origin/loop", "http://cdn.example/video", null)) {
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(if (destination == null) 200 else 302).message("Test").body("".toResponseBody())
                    .apply { if (destination != null) header("Location", destination) }.build()
            }.build()
            assertFailsWith<IOException> { route(false).playbackUrl("$origin/play", emptyMap(), client) }
        }
    }
}

package com.nuvio.app.features.streams

import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.addons.AddonResource
import com.nuvio.app.features.debrid.DebridSettings
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProgressiveSearchTest {
    @Test fun pendingThenMeasured() = exercise("pending", "local")
    @Test fun estimateDoesNotPoll() = exercise("estimate", "local")
    @Test fun stillPendingKeepsTheInitialChoice() = exercise("pending", "pending")

    private fun exercise(initial: String, followup: String) = runBlocking {
        StreamSearchSessions.clear()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val seen = CountDownLatch(1)
        val requests = CopyOnWriteArrayList<String>()
        val path = "/stream/movie/tt18270542.json?example=1"
        val confirmed = initial == "pending" && followup == "local"
        val base = "http://127.0.0.1:" + server.address.port
        server.createContext("/") { exchange ->
            val route = exchange.requestURI.toString()
            requests.add(route)
            val wait = route.endsWith("nuvioWait=1")
            val source = if (wait) followup else initial
            val v = if (wait && seen.await(3, TimeUnit.SECONDS)) 1080 else 2160
            val json = """{"streams":[{"name":"4K 🇪🇸","url":"https://example.org/a.mkv",
                "behaviorHints":{"nuvioMedia":{"source":"$source","cached":true,"resolution":$v,"audio":["es-es"]}}}]}"""
            val bytes=json.toByteArray()
            exchange.responseHeaders.add("Content-Type","application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val manifest=AddonManifest("test","Test","fixture","1",resources=listOf(AddonResource("stream",listOf("movie"))),
                types=listOf("movie"),transportUrl="$base/manifest.json?example=1")
            val targets=StreamSearchTargets("movie","tt18270542",null,null,
                listOf(InstalledStreamAddonTarget("Test","test",manifest)),emptyList(),emptyList())
            val events = mutableListOf<AddonStreamGroup>()
            withTimeout(12_000) {
                StreamSearchSessions.search(1, targets, false).collect {
                    val group = (it as StreamLoadCompletion.Addon).group
                    events.add(group)
                    if (events.size == 1) seen.countDown()
                }
            }
            assertEquals(if (initial == "pending") listOf(path, "$path&nuvioWait=1") else listOf(path), requests.toList())
            assertEquals(if (initial == "pending") 2 else 1, events.size)
            assertEquals(initial == "pending", events.first().isLoading)
            assertTrue(!events.last().isLoading)
            assertEquals(initial,events.first().streams.single().behaviorHints.nuvioMedia?.source)
            val first = movieAudioChoices(events.first().streams,DebridSettings(),false,"Ray Gunn").single()
            val last = movieAudioChoices(events.last().streams,DebridSettings(),false,"Ray Gunn").single()
            assertEquals("≈ 4K", first.qualityLabel)
            assertEquals(if (confirmed) "✓ 1080p" else "≈ 4K", last.qualityLabel)
            assertEquals(confirmed,last.media?.castilian)
            val again = StreamSearchSessions.search(1,targets,false).toList()
            assertEquals(events.last(), (again.last() as StreamLoadCompletion.Addon).group)
            assertEquals(events.size,requests.size)
        } finally {
            seen.countDown()
            server.stop(0)
            StreamSearchSessions.clear()
        }
        Unit
    }
}

package com.nuvio.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.addons.AddAddonResult
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.player.PlayerLaunchStore
import com.nuvio.app.features.player.getLanguageLabelForCode
import com.nuvio.app.features.streams.StreamLaunch
import com.nuvio.app.features.streams.StreamLaunchStore
import com.nuvio.app.features.streams.StreamsRepository
import com.nuvio.app.navigation.NuvioNavigator
import com.nuvio.app.navigation.PlayerRoute
import com.nuvio.app.navigation.StreamRoute
import com.nuvio.app.navigation.TabsRoute
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

class MovieAudioPlaybackTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun oneSearchTakesTheSelectedLanguageToThePlayerAndBackToHome() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = "http://127.0.0.1:${server.address.port}"
        val requests = AtomicInteger()
        server.createContext("/") { exchange ->
            val json = if (exchange.requestURI.path == "/manifest.json") {
                """{"id":"test.audio","name":"Audio test","version":"1.0.0","types":["movie"],"resources":["stream"],"catalogs":[]}"""
            } else {
                requests.incrementAndGet()
                """{"streams":[
                    {"description":"4K 🇬🇧","url":"$base/en.mkv"},
                    {"description":"720p [Esp]","url":"$base/small.mkv"},
                    {"description":"1080p 🇬🇧 / 🇪🇸","url":"$base/multi.mkv"}
                ]}"""
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, json.size.toLong())
            exchange.responseBody.use { it.write(json) }
        }
        server.start()
        val manifestUrl = "$base/manifest.json"
        val nav = NuvioNavigator(NavBackStack<NavKey>(TabsRoute))
        val movie = StreamLaunch(
            profileId = 1, type = "movie", videoId = "quicktest123", parentMetaId = "quicktest123",
            title = "Test Movie", manualSelection = true, resumePositionMs = 32100L,
        )
        var streamId: Long? = null
        try {
            assertIs<AddAddonResult.Success>(runBlocking { AddonRepository.addAddon(manifestUrl) })
            compose.setContent {
                NuvioTheme {
                    when (val route = nav.currentRoute) {
                        TabsRoute -> MovieAudioPicker(movie, false, {}, {}) { launch ->
                            val id = StreamLaunchStore.put(launch)
                            streamId = id
                            nav.navigate(StreamRoute(id, launch.title))
                        }
                        is StreamRoute -> StreamDestination(route, nav, false, { false }, { false }, {})
                        else -> Unit
                    }
                }
            }
            val label = runBlocking { getLanguageLabelForCode("es") }
            compose.waitUntil(10000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(label).performClick()
            compose.waitUntil(10000) { nav.currentRoute is PlayerRoute }
            compose.runOnIdle {
                val route = assertIs<PlayerRoute>(nav.currentRoute)
                val player = assertNotNull(PlayerLaunchStore.get(route.launchId))
                assertEquals("$base/multi.mkv", player.sourceUrl)
                assertEquals("es", player.quickPlayLanguage)
                assertEquals(32100L, player.initialPositionMs)
                assertEquals(listOf(TabsRoute, route), nav.routes)
                assertEquals(1, requests.get())
            }
        } finally {
            (nav.currentRoute as? PlayerRoute)?.let { PlayerLaunchStore.remove(it.launchId) }
            streamId?.let(StreamLaunchStore::remove)
            StreamsRepository.clear()
            AddonRepository.removeAddon(manifestUrl)
            server.stop(0)
        }
    }
}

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
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.WatchProgressPlaybackSession
import com.nuvio.app.features.watchprogress.WatchProgressRepository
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
    fun oneSearchTakesTheSelectedLanguageToThePlayerAndBackToHome() = play(resume = false)

    @Test
    fun startedMovieResumesItsLowerResolutionSourceWithoutAskingForAudioAgain() = play(resume = true)

    @Test
    fun startedSeriesResumesTheSameEpisodeWithoutOpeningTheSourceList() = play(resume = true, series = true)

    private fun play(resume: Boolean, series: Boolean = false) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = "http://127.0.0.1:${server.address.port}"
        val requests = AtomicInteger()
        server.createContext("/") { exchange ->
            val json = if (exchange.requestURI.path == "/manifest.json") {
                """{"id":"test.audio","name":"Audio test","version":"1.0.0","types":["movie","series"],"resources":["stream"],"catalogs":[]}"""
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
        val type = if (series) "series" else "movie"
        val id = "quicktest$type$resume"
        val videoId = if (series) "$id:2:5" else id
        val poster = MetaPreview(id, type, "Test Movie")
        // A saved playback session must exceed the five-minute progress threshold.
        val position = if (resume) 321_000L else 32_100L
        val movie = StreamLaunch(
            profileId = 1, type = type, videoId = videoId, parentMetaId = id,
            title = poster.name, manualSelection = true, resumePositionMs = position,
            seasonNumber = if (series) 2 else null, episodeNumber = if (series) 5 else null,
            resumePrevious = resume,
        )
        var streamId: Long? = null
        try {
            assertIs<AddAddonResult.Success>(runBlocking { AddonRepository.addAddon(manifestUrl) })
            if (resume) {
                val session = WatchProgressPlaybackSession(
                    profileId = ProfileRepository.activeProfileId,
                    contentType = type, parentMetaId = id, parentMetaType = type, videoId = videoId,
                    title = movie.title, seasonNumber = movie.seasonNumber, episodeNumber = movie.episodeNumber,
                    poster = "$base/poster", background = "$base/backdrop",
                    lastSourceUrl = "$base/small.mkv", lastAudioLanguage = if (series) null else "es",
                )
                WatchProgressRepository.flushPlaybackProgress(
                    session, PlayerPlaybackSnapshot(isLoading = false, positionMs = position, durationMs = 3600000L),
                    syncRemote = false,
                )
                val started = assertNotNull(poster.startedItem())
                assertEquals(true, started.hasPlaybackToResume)
                assertEquals(false, started.copy(isNextUp = true).hasPlaybackToResume)
                assertEquals(videoId, started.videoId)
                assertEquals(position, started.resumePositionMs)
                val resumeId = StreamLaunchStore.put(movie.copy(resumePositionMs = started.resumePositionMs))
                streamId = resumeId
                nav.navigate(StreamRoute(resumeId, movie.title))
            }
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
            if (!resume) {
                val label = runBlocking { getLanguageLabelForCode("es") }
                compose.waitUntil(10000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText(label).performClick()
            }
            compose.waitUntil(10000) { nav.currentRoute is PlayerRoute }
            compose.runOnIdle {
                val route = assertIs<PlayerRoute>(nav.currentRoute)
                val player = assertNotNull(PlayerLaunchStore.get(route.launchId))
                assertEquals(if (resume) "$base/small.mkv" else "$base/multi.mkv", player.sourceUrl)
                assertEquals(if (series) null else "es", player.quickPlayLanguage)
                assertEquals(videoId, player.videoId)
                assertEquals(movie.seasonNumber, player.seasonNumber)
                assertEquals(movie.episodeNumber, player.episodeNumber)
                if (!resume) assertEquals(listOf("$base/small.mkv"), player.quickPlayFallbacks.map { it.url })
                assertEquals(position, player.initialPositionMs)
                assertEquals(listOf(TabsRoute, route), nav.routes)
                assertEquals(1, requests.get())
            }
        } finally {
            (nav.currentRoute as? PlayerRoute)?.let { PlayerLaunchStore.remove(it.launchId) }
            streamId?.let(StreamLaunchStore::remove)
            if (resume) WatchProgressRepository.clearProgress(videoId, id)
            StreamsRepository.clear()
            AddonRepository.removeAddon(manifestUrl)
            server.stop(0)
        }
    }
}

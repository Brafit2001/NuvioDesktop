package com.nuvio.app

import androidx.compose.ui.test.junit4.createComposeRule
import com.nuvio.app.features.player.AvailableLanguageOptions
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.debrid.DebridSettings
import com.nuvio.app.features.player.AudioTrack
import com.nuvio.app.features.player.getLanguageLabelForCode
import com.nuvio.app.features.player.movieAudioTrackIndex
import com.nuvio.app.features.streams.MovieAudioChoice
import com.nuvio.app.features.streams.StreamClientResolve
import com.nuvio.app.features.streams.StreamClientResolveParsed
import com.nuvio.app.features.streams.StreamClientResolveRaw
import com.nuvio.app.features.streams.StreamClientResolveStream
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamParser
import com.nuvio.app.features.streams.movieAudioChoices
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.home_movie_streams
import org.jetbrains.compose.resources.getString
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun source(label: String) = StreamItem(
    addonId = "addon:test", addonName = "Test", description = label, url = "https://example.org/movie.mkv",
)

private fun options(vararg items: StreamItem) =
    movieAudioChoices(items.toList(), DebridSettings(), p2pEnabled = false, movieTitle = "The Italian Job")

private fun measuredMovie(audio: String = "es-es", resolution: Int = 1080, cached: Boolean = true) =
    StreamParser.parse(
        """{"streams":[{"name":"🔥4K UHD 🇪🇸","description":"📝 🇪🇸","url":"https://example.org/$audio/$resolution",
            "behaviorHints":{"filename":"Film.Spanish.2160p.mkv","nuvioMedia":{"source":"stremthru",
            "cached":$cached,"resolution":$resolution,"audio":["$audio"],"subtitles":["es"]}}}]}""",
        "AIOStreams", "addon:nuvio"
    ).single()

class MovieAudioSelectionTest {
    @Test fun measuredTracksOverrideFilenameAndNeverPromoteSubtitlesOrUncachedFiles() {
        val en = measuredMovie("en")
        assertEquals("en", options(en).single().language)
        assertTrue(options(measuredMovie("und")).isEmpty())
        assertTrue(options(measuredMovie(cached = false)).isEmpty())
        val spain = measuredMovie()
        val estimate = source("4K [Esp]")
        val choice = options(estimate, spain, measuredMovie("es", 2160, cached = false)).single()
        assertEquals(listOf(spain, estimate), choice.streams)
        assertEquals("✓ 1080p", choice.qualityLabel)
    }

    @Test fun ghostSoldierPrefersVerifiedSpanish4kAndBreaksTiesByRegion() {
        val spain = measuredMovie()
        val generic = measuredMovie("es", 2160)
        val latino = measuredMovie("es-419", 2160)
        val englishWithSpanishSubs = measuredMovie("en", 2160)
        val estimate = source("4K [Esp]")
        val rows = options(latino, englishWithSpanishSubs, estimate, spain, generic).associateBy { it.language }
        val choice = rows.getValue("es")
        assertEquals(listOf(generic, spain, estimate), choice.streams)
        assertEquals(2160, choice.resolution)
        assertEquals("✓ 4K", choice.qualityLabel)
        assertEquals(false, choice.media?.castilian)
        assertEquals(listOf(latino), rows.getValue("es-419").streams)
        val spain4k = measuredMovie("es-es", 2160)
        assertEquals(listOf(spain4k, generic, spain), options(generic, spain, spain4k).single().streams)
        assertEquals(spain, options(latino, englishWithSpanishSubs, spain).first { it.language == "es" }.streams.single())
    }

    @Test fun explicitSpainBeatsGenericAndCannotFallBackToLatino() {
        val tracks = listOf(
            AudioTrack(0, "a", "Spanish", "spa", isSelected = true),
            AudioTrack(1, "b", "Spanish (Latin America)", "spa"),
            AudioTrack(2, "c", "Castellano", "spa"),
        )
        assertEquals(2, movieAudioTrackIndex(tracks, "es"))
        assertEquals(1, movieAudioTrackIndex(tracks, "es-419"))
        assertEquals(-1, movieAudioTrackIndex(listOf(tracks[1]), "es"))
        assertEquals(-1, movieAudioTrackIndex(listOf(tracks[2]), "es-419"))
    }

    @Test
    fun onlyPlayableSourcesWithTheRequestedAudioAreRanked() {
        val link = source("4K [Esp]").copy(url = null, externalUrl = "https://example.org/reviews")
        val en = source("4K BluRay 🇬🇧")
        val es = source("1080p BluRay [Esp]")
        val multi = source("2160p WEBRip\n🇬🇧 / 🇪🇸 / 🇫🇷")
        val options = options(link, en, es, multi).associateBy { it.language }
        assertEquals(setOf("es", "en", "fr"), options.keys)
        assertEquals(listOf(multi, es), options.getValue("es").streams)
        assertEquals(listOf(en, multi), options.getValue("en").streams)
        assertEquals(2160, options.getValue("es").resolution)
    }

    @Test
    fun noLanguageIsInferredFromTitleSubtitlesOrUnspecifiedMultiAudio() {
        assertTrue(options(source("The.Italian.Job.1080p.MULTI\nSubs: English 🇪🇸")).isEmpty())
    }

    @Test
    fun subtitleFlagsStayOutOfAudioEvenWithoutASeparator() {
        fun languages(label: String) = options(source(label)).map { it.language }.toSet()
        assertEquals(setOf("en"), languages("🗣️ 🇬🇧📝 🇪🇸 / 🇬🇧"))
        assertEquals(setOf("ru", "en"), languages("🗣️ 🇷🇺 / 🇬🇧📝 🇪🇸"))
        assertEquals(setOf("en"), languages("🗣️ Audio · 🇬🇧  📝 Subtítulos · 🇪🇸"))
        assertTrue(languages("📝 🇪🇸").isEmpty())
        assertTrue(languages("VOSE 🇪🇸").isEmpty())
        assertEquals(setOf("es"), languages("📝 🇬🇧\n🗣️ 🇪🇸"))
        assertEquals(setOf("es"), languages("🗣️ 🇪🇸 📝 🇬🇧"))
    }

    @Test
    fun structuredLanguagesTakePrecedenceAndAliasesCollapse() {
        val parsed = StreamClientResolveParsed(languages = listOf("spa", "Spanish", "es", "eng"))
        val item = source("1080p 🇫🇷").copy(clientResolve = StreamClientResolve(
            stream = StreamClientResolveStream(StreamClientResolveRaw(parsed = parsed)),
        ))
        assertEquals(listOf("en", "es"), options(item).map { it.language })
    }

    @Test
    fun lowerResolutionBeatsACameraRecordingAndVariantsStaySeparate() {
        val good = source("720p Castellano")
        val cam = source("2160p CAM Español")
        val latin = source("1080p Latino")
        val options = options(cam, good, latin).associateBy { it.language }
        assertEquals(listOf(good, cam), options.getValue("es").streams)
        assertEquals(listOf(latin), options.getValue("es-419").streams)
    }

    @Test
    fun unknownLanguageNeedsAnIdentifiableAudioLabel() {
        val tracks = listOf(
            AudioTrack(0, "1", "Track 1 (5.1, AAC)", null, isSelected = true),
            AudioTrack(1, "2", "Castellano (5.1, AC3)", "und"),
            AudioTrack(2, "3", "English (Stereo, AAC)", "und"),
        )
        assertEquals(1, movieAudioTrackIndex(tracks, "es"))
        assertEquals(2, movieAudioTrackIndex(tracks, "en"))
        assertEquals(-1, movieAudioTrackIndex(tracks.take(1), "es"))
    }

    @Test
    fun selectedAudioOverridesTheDefaultAndMatchesIsoCodes() {
        val tracks = listOf(
            AudioTrack(0, "a", "English", "eng", isSelected = true),
            AudioTrack(1, "b", "Latino", "es-419"),
            AudioTrack(2, "c", "Castellano", "spa"),
        )
        assertEquals(2, movieAudioTrackIndex(tracks, "es"))
        assertEquals(1, movieAudioTrackIndex(tracks, "es-419"))
        assertEquals(-1, movieAudioTrackIndex(tracks, "ja"))
    }
}

class MovieAudioDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun measuredQualityAndSpainAreVisibleBeforePlayback() {
        val choices = options(measuredMovie())
        var selected: MovieAudioChoice? = null
        compose.setContent {
            NuvioTheme { MovieAudioDialog("Test", choices, false, false, { selected = it }, {}, {}, {}) }
        }
        compose.onNodeWithText("🇪🇸").assertExists()
        compose.onNodeWithText("✓ 1080p").assertExists()
        compose.onNodeWithText("Castellano").performClick()
        compose.runOnIdle { assertEquals("es", selected?.language) }
    }

    @Test fun selectSpanish4kWithoutClaimingAnUnspecifiedRegion() {
        val uhd = measuredMovie("es", 2160)
        val choices = options(measuredMovie(), uhd, measuredMovie("es-419", 1080))
        var selected: MovieAudioChoice? = null
        compose.setContent {
            NuvioTheme { MovieAudioDialog("Test", choices, false, false, { selected = it }, {}, {}, {}) }
        }
        compose.onNodeWithText("🇪🇸").assertExists()
        compose.onNodeWithText("🇲🇽").assertExists()
        compose.onNodeWithText("Castellano").assertDoesNotExist()
        compose.onNodeWithText("✓ 4K").performClick()
        compose.runOnIdle { assertEquals(uhd, selected?.streams?.first()) }
    }

    @Test
    fun languagesHaveFlagsWithEnglishAndSpanishFirst() {
        val choices = options(source("4K 🇯🇵 / 🇫🇷"), source("1080p 🇪🇸 / 🇬🇧"))
        compose.setContent {
            NuvioTheme {
                MovieAudioDialog("Test", choices, false, false, {}, {}, {}, {})
            }
        }
        val rows = listOf("🇬🇧", "🇪🇸", "🇯🇵", "🇫🇷").map {
            compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top
        }
        assertTrue(rows.zipWithNext().all { (first, next) -> first < next })
        assertEquals("🇲🇽", movieLanguageFlag("es-419"))
        assertEquals("🇧🇷", movieLanguageFlag("pt-BR"))
        assertTrue(AvailableLanguageOptions.all { movieLanguageFlag(it.code).length == 4 })
    }

    @Test
    fun clickingALanguageHandsOffTheBestSourceWithoutAnotherClick() {
        var selected: MovieAudioChoice? = null
        val best = source("4K 🇬🇧 / 🇪🇸")
        val choices = options(source("1080p [Esp]"), best)
        compose.setContent {
            NuvioTheme {
                MovieAudioDialog("Test", choices, false, false, { selected = it }, {}, {}, {})
            }
        }
        compose.onNodeWithText(runBlocking { getLanguageLabelForCode("es") }).performClick()
        compose.runOnIdle {
            assertEquals("es", selected?.language)
            assertEquals(best, selected?.streams?.first())
        }
    }

    @Test
    fun unknownAudioOffersManualSelectionAndDismissWithoutAutoplay() {
        var dismissed = false
        var manual = false
        compose.setContent {
            NuvioTheme {
                MovieAudioDialog("Test", emptyList(), false, false, { error("Unexpected play") },
                    { dismissed = true }, {}, { manual = true })
            }
        }
        compose.onNodeWithText(runBlocking { getString(Res.string.home_movie_streams) }).performClick()
        compose.onNodeWithText(runBlocking { getString(Res.string.action_close) }).performClick()
        compose.runOnIdle { assertTrue(dismissed && manual) }
    }
}

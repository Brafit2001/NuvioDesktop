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

class MovieAudioSelectionTest {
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

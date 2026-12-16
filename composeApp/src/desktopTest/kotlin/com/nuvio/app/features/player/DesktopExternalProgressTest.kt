package com.nuvio.app.features.player

import com.nuvio.app.features.home.buildHomeContinueWatchingItems
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.tracking.TrackingAuthProvider
import com.nuvio.app.features.tracking.TrackingCapability
import com.nuvio.app.features.tracking.TrackingProviderDescriptor
import com.nuvio.app.features.tracking.TrackingProviderId
import com.nuvio.app.features.tracking.TrackingProviderRegistry
import com.nuvio.app.features.tracking.TrackingScrobbleAction
import com.nuvio.app.features.tracking.TrackingScrobbleEvent
import com.nuvio.app.features.tracking.TrackingScrobbler
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watching.sync.ProgressSyncAdapter
import com.nuvio.app.features.watching.sync.WatchedSyncAdapter
import com.nuvio.app.features.watchprogress.WatchProgressCodec
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressPlaybackSession
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.WatchProgressStorage
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class DesktopExternalProgressTest {
    @Test
    fun liveProgressAndEarlyExit() = runBlocking {
        ProgressFixture("tt9010123").use { fixture ->
            val tracker = ExternalPlaybackTracker(fixture.session, this)
            tracker.update(ExternalPlaybackSample(400_000, 4_000_000, true), 0)
            assertEquals(400_000L, fixture.homeItem()?.resumePositionMs)
            tracker.update(ExternalPlaybackSample(600_000, 4_000_000, true), 200_000)
            assertEquals(0.15f, fixture.homeItem()?.progressFraction)
            tracker.update(ExternalPlaybackSample(640_000, 4_000_000, false), 240_000)
            tracker.update(ExternalPlaybackSample(640_000, 4_000_000, false), 260_000)
            assertEquals(640_000L, fixture.homeItem()?.resumePositionMs)
            tracker.update(ExternalPlaybackSample(640_000, 4_000_000, true), 280_000)
            tracker.update(ExternalPlaybackSample(1_120_000, 4_000_000, true), 290_000)
            tracker.update(ExternalPlaybackSample(1_600_000, 4_000_000, true), 300_000)
            withTimeout(3_000) {
                while (fixture.homeItem()?.resumePositionMs != 1_600_000L) delay(20)
            }
            tracker.update(ExternalPlaybackSample(1_660_000, 4_000_000, true), 360_000)
            val result = assertNotNull(tracker.finish())
            assertTrue(result.endedByUser)
            recordExternalPlaybackProgress(result, null)
            assertEquals(1_660_000L, fixture.homeItem()?.resumePositionMs)
            assertEquals(listOf("start", "pause", "start", "stop", "start", "stop"), fixture.actions)
            assertEquals(listOf(10.0, 16.0, 16.0, 40.0, 40.0, 41.5), fixture.events.map { it.progressPercent })
            assertTrue(fixture.events.all { it.media.ids.imdb == fixture.session.videoId })
            assertNull(tracker.finish())
            fixture.awaitPush(640_000L)
            fixture.awaitPush(1_600_000L)
            fixture.awaitPush(1_660_000L)
        }
    }

    @Test
    fun completionRemovesContinueWatchingAndRecordsHistory() = runBlocking {
        ProgressFixture("tt9010124").use { fixture ->
            val tracker = ExternalPlaybackTracker(fixture.session, this)
            tracker.update(ExternalPlaybackSample(400_000, 4_000_000, true))
            assertNotNull(fixture.homeItem())
            tracker.update(ExternalPlaybackSample(3_980_000, 4_000_000, false, ended = true))
            val result = assertNotNull(tracker.finish())
            recordExternalPlaybackProgress(result, null)
            assertNull(fixture.homeItem())
            assertTrue(WatchedRepository.isWatched(fixture.session.videoId, "movie"))
            assertEquals(listOf("start", "stop"), fixture.actions)
            assertEquals(100.0, fixture.events.last().progressPercent)
            fixture.awaitPush(4_000_000L)
            withTimeout(3_000) { fixture.watchedPush.await() }
        }
    }

    @Test
    fun episodeSeekUsesTheConnectedProvidersPolicy() = runBlocking {
        ProgressFixture("tt9010126", TrackingProviderId.SIMKL).use { fixture ->
            val series = fixture.session.copy(
                contentType = "series",
                parentMetaType = "series",
                videoId = "tt9010126:2:4",
                seasonNumber = 2,
                episodeNumber = 4,
                episodeTitle = "Episode four",
            )
            val tracker = ExternalPlaybackTracker(series, this)
            tracker.update(ExternalPlaybackSample(1_900_000, 4_000_000, true), 0)
            tracker.update(ExternalPlaybackSample(900_000, 4_000_000, true), 500)
            fixture.awaitPush(900_000L)
            recordExternalPlaybackProgress(assertNotNull(tracker.finish()), fixture.session)
            val item = WatchProgressRepository.resumeEntryForSeries(series.parentMetaId)
            assertEquals(series.videoId, item?.videoId)
            assertEquals(900_000L, item?.lastPositionMs)
            assertEquals(listOf("start", "stop"), fixture.actions)
            val event = fixture.events.last()
            assertEquals(22.5, event.progressPercent)
            assertEquals(2, event.media.episode?.season)
            assertEquals(4, event.media.episode?.number)
            assertEquals(series.parentMetaId, event.media.ids.imdb)
        }
    }

    @Test
    fun pausedSeekUpdatesHomeEvenAfterALongPause() = runBlocking {
        ProgressFixture("tt9010127").use { fixture ->
            val tracker = ExternalPlaybackTracker(fixture.session, this)
            tracker.update(ExternalPlaybackSample(400_000, 4_000_000, true), 0)
            tracker.update(ExternalPlaybackSample(420_000, 4_000_000, false), 20_000)
            tracker.update(ExternalPlaybackSample(820_000, 4_000_000, false), 620_000)
            fixture.awaitPush(420_000L)
            fixture.awaitPush(820_000L)
            assertEquals(820_000L, fixture.homeItem()?.resumePositionMs)
            tracker.update(ExternalPlaybackSample(0, 4_000_000, false), 640_000)
            recordExternalPlaybackProgress(assertNotNull(tracker.finish()), null)
            assertEquals(listOf("start", "pause", "stop"), fixture.actions)
            assertEquals(0.0, fixture.events.last().progressPercent)
        }
    }

    @Test
    fun finalPositionIsVisibleWhileStartScrobbleIsPending() = runBlocking {
        ProgressFixture("tt9010128").use { fixture ->
            val gate = CompletableDeferred<Unit>()
            fixture.beforeScrobble = { gate.await() }
            val tracker = ExternalPlaybackTracker(fixture.session, this)
            tracker.update(ExternalPlaybackSample(400_000, 4_000_000, true), 0)
            tracker.update(ExternalPlaybackSample(520_000, 4_000_000, true), 120_000)
            val finishing = async(start = CoroutineStart.UNDISPATCHED) { tracker.finish() }
            try {
                assertEquals(520_000L, fixture.homeItem()?.resumePositionMs)
                assertTrue(fixture.events.isEmpty())
            } finally {
                gate.complete(Unit)
            }
            recordExternalPlaybackProgress(assertNotNull(finishing.await()), null)
            assertEquals(listOf("start", "stop"), fixture.actions)
            fixture.awaitPush(520_000L)
        }
    }

    @Test
    fun invalidSamplesAndOtherProfilesDoNotScrobble() = runBlocking {
        ProgressFixture("tt9010125").use { fixture ->
            val other = fixture.session.copy(profileId = 99)
            val tracker = ExternalPlaybackTracker(other, this)
            tracker.update(ExternalPlaybackSample(0, 182_000, true))
            tracker.update(ExternalPlaybackSample(10_000, 182_000, false))
            tracker.update(ExternalPlaybackSample(5_000, 0, true))
            tracker.update(ExternalPlaybackSample(5_000, 30_000, true, ended = true))
            assertNull(tracker.finish())
            tracker.update(ExternalPlaybackSample(400_000, 3_640_000, true))
            recordExternalPlaybackProgress(assertNotNull(tracker.finish()), fixture.session)
            assertNull(fixture.homeItem())
            assertTrue(fixture.events.isEmpty())
            fixture.awaitPush(400_000L)
            val stored = WatchProgressCodec.decodeEntries(assertNotNull(WatchProgressStorage.loadPayload(other.profileId)))
            assertEquals(400_000L, stored.single { it.videoId == other.videoId }.lastPositionMs)
        }
    }
}

internal class ProgressFixture(
    id: String,
    private val provider: TrackingProviderId = TrackingProviderId.TRAKT,
) : AutoCloseable {
    private val sync = WatchProgressRepository.syncAdapter
    private val watched = WatchedRepository.syncAdapter
    private val auth = requireNotNull(TrackingProviderRegistry.authProvider(provider))
    private val scrobbler = requireNotNull(TrackingProviderRegistry.scrobbler(provider))
    val session = WatchProgressPlaybackSession(
        profileId = ProfileRepository.activeProfileId,
        contentType = "movie",
        parentMetaId = id,
        parentMetaType = "movie",
        videoId = id,
        title = "External playback",
        poster = "poster",
        background = "background",
    )
    val actions = mutableListOf<String>()
    val events = mutableListOf<TrackingScrobbleEvent>()
    val pushes = CopyOnWriteArrayList<WatchProgressEntry>()
    val watchedPush = CompletableDeferred<Unit>()
    var beforeScrobble: suspend () -> Unit = {}

    suspend fun awaitPush(position: Long) {
        withTimeout(3_000) {
            while (pushes.none { it.lastPositionMs == position }) delay(20)
        }
    }

    init {
        WatchProgressRepository.ensureLoaded()
        WatchedRepository.ensureLoaded()
        WatchProgressRepository.syncAdapter = object : ProgressSyncAdapter by sync {
            override suspend fun push(profileId: Int, entries: Collection<WatchProgressEntry>) {
                pushes.addAll(entries)
            }
        }
        WatchedRepository.syncAdapter = object : WatchedSyncAdapter by watched {
            override suspend fun push(profileId: Int, items: Collection<WatchedItem>) {
                if (items.any { it.id == session.parentMetaId }) watchedPush.complete(Unit)
            }
        }
        TrackingProviderRegistry.register(object : TrackingAuthProvider by auth {
            override val descriptor = TrackingProviderDescriptor(provider, "Test", setOf(TrackingCapability.SCROBBLE))
            override val isAuthenticated = MutableStateFlow(true)
        })
        TrackingProviderRegistry.registerScrobbler(object : TrackingScrobbler {
            override val providerId = provider
            override val seekScrobblePolicy = scrobbler.seekScrobblePolicy
            override suspend fun scrobble(profileId: Int, action: TrackingScrobbleAction, event: TrackingScrobbleEvent) {
                beforeScrobble()
                actions.add(action.wireValue)
                events.add(event)
            }
        })
    }

    fun homeItem() = buildHomeContinueWatchingItems(
        visibleEntries = WatchProgressRepository.uiState.value.continueWatchingEntries,
        nextUpItemsBySeries = emptyMap(),
    ).singleOrNull { it.videoId == session.videoId }

    override fun close() {
        TrackingProviderRegistry.registerScrobbler(scrobbler)
        TrackingProviderRegistry.register(auth)
        WatchProgressRepository.syncAdapter = sync
        WatchedRepository.syncAdapter = watched
    }
}

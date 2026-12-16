package com.nuvio.app.features.library

import com.nuvio.app.features.watched.WatchedItem
import kotlin.test.Test
import kotlin.test.assertEquals

class WatchedMovieLibraryCleanupTest {
    private val savedMovie = libraryItem("tt1", "movie", savedAt = 100L)
    private val resavedMovie = libraryItem("tt2", "movie", savedAt = 500L)
    private val series = libraryItem("tt3", "series", savedAt = 100L)
    private val unwatchedMovie = libraryItem("tt4", "movie", savedAt = 100L)
    private val library = listOf(savedMovie, resavedMovie, series, unwatchedMovie)
    private val watched = listOf(
        watched("tt1", "movie", markedAt = 200L),
        watched("tt2", "movie", markedAt = 300L),
        watched("tt3", "series", markedAt = 300L),
        watched("tt4", "series", markedAt = 300L, season = 1, episode = 1),
    )

    @Test
    fun `movies watched after saving leave the library`() {
        assertEquals(
            listOf(savedMovie),
            watchedMovieLibraryRemovals(library, watched, includeWatchedBeforeSaving = false),
        )
    }

    @Test
    fun `first pass also removes movies watched before saving`() {
        assertEquals(
            listOf(savedMovie, resavedMovie),
            watchedMovieLibraryRemovals(library, watched, includeWatchedBeforeSaving = true),
        )
    }

    private fun libraryItem(id: String, type: String, savedAt: Long) =
        LibraryItem(id = id, type = type, name = id, savedAtEpochMs = savedAt)

    private fun watched(id: String, type: String, markedAt: Long, season: Int? = null, episode: Int? = null) =
        WatchedItem(id = id, type = type, name = id, season = season, episode = episode, markedAtEpochMs = markedAt)
}

package com.nuvio.app.features.library

import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.WatchedRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/**
 * Keeps watched movies out of the local Nuvio library.
 *
 * A movie leaves the library when it is marked watched after it was saved. The first pass per
 * profile also removes movies watched before they were saved; later, saving a watched movie again
 * keeps it until it is watched again.
 */
internal object WatchedMovieLibraryCleanup {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    fun startObserving() {
        if (job?.isActive == true) return
        job = scope.launch {
            combine(LibraryRepository.uiState, WatchedRepository.uiState) { _, watched -> watched }
                .filter { it.isLoaded }
                .collect { watched ->
                    LibraryRepository.removeWatchedMovies(watched.items, WatchedRepository.loadedProfileId)
                }
        }
    }
}

internal fun watchedMovieLibraryRemovals(
    libraryItems: List<LibraryItem>,
    watchedItems: List<WatchedItem>,
    includeWatchedBeforeSaving: Boolean,
): List<LibraryItem> {
    val watchedAtById = watchedItems
        .filter { it.type.isMovieType() && it.season == null && it.episode == null }
        .groupBy { it.id }
        .mapValues { (_, marks) -> marks.maxOf(WatchedItem::markedAtEpochMs) }
    return libraryItems.filter { item ->
        val watchedAt = watchedAtById[item.id] ?: return@filter false
        item.type.isMovieType() && (includeWatchedBeforeSaving || watchedAt >= item.savedAtEpochMs)
    }
}

private fun String.isMovieType(): Boolean = equals("movie", ignoreCase = true)

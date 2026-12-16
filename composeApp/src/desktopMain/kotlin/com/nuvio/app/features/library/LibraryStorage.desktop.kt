package com.nuvio.app.features.library

import com.nuvio.app.core.storage.DesktopStorage

internal actual object LibraryStorage {
    private val store = DesktopStorage.store("nuvio_library")

    actual fun loadPayload(profileId: Int): String? =
        store.getString("library_$profileId")

    actual fun savePayload(profileId: Int, payload: String) {
        store.putString("library_$profileId", payload)
    }

    actual fun hasRemovedWatchedMovies(profileId: Int): Boolean =
        store.getBoolean("watched_movies_removed_$profileId") == true

    actual fun markWatchedMoviesRemoved(profileId: Int) {
        store.putBoolean("watched_movies_removed_$profileId", true)
    }
}

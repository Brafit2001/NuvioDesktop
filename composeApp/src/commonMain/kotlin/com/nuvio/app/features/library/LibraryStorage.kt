package com.nuvio.app.features.library

internal expect object LibraryStorage {
    fun loadPayload(profileId: Int): String?
    fun savePayload(profileId: Int, payload: String)
    fun hasRemovedWatchedMovies(profileId: Int): Boolean
    fun markWatchedMoviesRemoved(profileId: Int)
}

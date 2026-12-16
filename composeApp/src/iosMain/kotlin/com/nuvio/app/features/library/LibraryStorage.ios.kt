package com.nuvio.app.features.library

import platform.Foundation.NSUserDefaults

actual object LibraryStorage {
    private fun payloadKey(profileId: Int) = "library_payload_$profileId"

    actual fun loadPayload(profileId: Int): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(payloadKey(profileId))

    actual fun savePayload(profileId: Int, payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(payload, forKey = payloadKey(profileId))
    }

    actual fun hasRemovedWatchedMovies(profileId: Int): Boolean =
        NSUserDefaults.standardUserDefaults.boolForKey("watched_movies_removed_$profileId")

    actual fun markWatchedMoviesRemoved(profileId: Int) {
        NSUserDefaults.standardUserDefaults.setBool(true, forKey = "watched_movies_removed_$profileId")
    }
}

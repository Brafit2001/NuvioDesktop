package com.nuvio.app.features.details

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FilmAffinityTest {
    @Test
    fun moviesUseExplicitImdbThenCatalogIds() {
        assertEquals("tt0133093", filmAffinityId("movie", "tmdb:603", "tt0133093"))
        assertEquals("tt0133093", filmAffinityId("movie", "tt0133093"))
        assertEquals("tmdb:603", filmAffinityId("movie", "tmdb:603"))
    }

    @Test
    fun neverResolveShowsOrAmbiguousIds() {
        assertNull(filmAffinityId("series", "tt0133093"))
        assertNull(filmAffinityId("movie", "603"))
        assertNull(filmAffinityId("movie", "tt0133093:1:2"))
        assertNull(filmAffinityId("movie", "tt0133093?token=private"))
    }
}

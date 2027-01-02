package com.nuvio.app.features.details

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import com.nuvio.app.core.network.createFilmAffinityHttpClient
import com.nuvio.app.core.network.readBoundedResponseBody
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private val imdbMovie = Regex("tt[0-9]{7,10}")
private val tmdbMovie = Regex("tmdb:[1-9][0-9]{0,9}")
private val rating = Regex("(?:[1-9]\\.[0-9]|10\\.0)")
private val client by lazy { createFilmAffinityHttpClient() }

internal fun filmAffinityId(type: String, id: String, imdbId: String? = null): String? {
    if (!type.equals("movie", ignoreCase = true)) return null
    return imdbId?.takeIf(imdbMovie::matches)
        ?: id.takeIf { imdbMovie.matches(it) || tmdbMovie.matches(it) }
}

internal suspend fun filmAffinityRating(baseUrl: String, id: String): String? {
    return try {
        val response = client.get("${baseUrl.trimEnd('/')}/movie/$id") {
            timeout {
                connectTimeoutMillis = 1_500
                requestTimeoutMillis = 16_000
            }
        }
        if (response.status != HttpStatusCode.OK) return null
        readBoundedResponseBody(response.bodyAsChannel(), response.contentLength(), maxBytes = 16)
            .trim().takeIf(rating::matches)?.replace('.', ',')
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

@Composable
internal fun rememberFilmAffinity(id: String?, preview: Boolean = false): String? {
    val baseUrl = FilmAffinityConfig.BASE_URL
    if (id == null || baseUrl.isBlank()) return null
    // A recycled preview must never display the previous movie's score.
    return key(id) {
        produceState<String?>(null) {
            if (preview) delay(450)
            value = filmAffinityRating(baseUrl, id)
        }.value
    }
}

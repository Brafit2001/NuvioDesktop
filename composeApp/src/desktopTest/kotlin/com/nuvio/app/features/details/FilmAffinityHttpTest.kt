package com.nuvio.app.features.details

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class FilmAffinityHttpTest {
    @Test
    fun onlyDisplayValidScoresForTheRequestedMovie() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        fun respond(id: String, status: Int, body: String) {
            server.createContext("/movie/$id") { exchange ->
                exchange.sendResponseHeaders(status, if (body.isEmpty()) -1L else body.length.toLong())
                exchange.responseBody.use { it.write(body.toByteArray()) }
            }
        }
        respond("tt0133093", 200, "7.9")
        respond("tt0068646", 204, "")
        respond("tt15006566", 503, "9.0")
        respond("tt1375666", 200, "11.1")
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/"
            assertEquals("7,9", filmAffinityRating(url, "tt0133093"))
            assertNull(filmAffinityRating(url, "tt0068646"))
            assertNull(filmAffinityRating(url, "tt15006566"))
            assertNull(filmAffinityRating(url, "tt1375666"))
        } finally {
            server.stop(0)
        }
    }
}

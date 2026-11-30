package app.simple.felicity.server

import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.repository.database.instances.AudioDatabase
import app.simple.felicity.repository.models.Audio
import app.simple.felicity.repository.repositories.SongStatRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.net.HttpURLConnection
import java.net.URL

/**
 * Starts the real NanoHTTPD server on an ephemeral port and talks to it over localhost.
 * Pins the JSON contract of the read-only endpoints used by the web UI.
 */
@RunWith(RobolectricTestRunner::class)
class MusicHttpServerTest {

    private lateinit var context: android.content.Context
    private lateinit var server: MusicHttpServer

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        SharedPreferences.init(context)
        SharedPreferences.getSharedPreferences().edit().clear().commit()

        val dao = AudioDatabase.getInstance(context).audioDao()!!
        kotlinx.coroutines.runBlocking {
            dao.insertBatch(listOf(
                    song(1, "First Song", "Album A", "Artist A"),
                    song(2, "Second Song", "Album B", "Artist B")
            ))
        }

        server = MusicHttpServer(context, 0, SongStatRepository(context))
        server.start(5_000, false)
    }

    @After
    fun tearDown() {
        server.stop()
    }

    @Test
    fun `songs endpoint lists the library as json`() {
        val (code, body) = get("/api/songs")

        assertEquals(200, code)
        assertTrue(body.contains("First Song"))
        assertTrue(body.contains("Second Song"))
    }

    @Test
    fun `albums endpoint groups songs by album`() {
        val (code, body) = get("/api/albums")

        assertEquals(200, code)
        assertTrue(body.contains("Album A"))
        assertTrue(body.contains("Album B"))
    }

    @Test
    fun `unknown path returns 404`() {
        assertEquals(404, get("/does-not-exist").first)
    }

    @Test
    fun `recorded play events raise the play count`() {
        assertEquals(200, get("/api/songs").first)

        assertEquals(200, request("POST", "/api/songs/1/played").first)
        assertEquals(200, request("POST", "/api/songs/1/played").first)

        val stat = kotlinx.coroutines.runBlocking {
            AudioDatabase.getInstance(context).songStatDao().getStatByHash(53_000_001L)
        }
        assertEquals(2, stat!!.playCount)
    }

    @Test
    fun `posting a play event for an unknown song returns 404`() {
        assertEquals(404, request("POST", "/api/songs/999/played").first)
    }

    @Test
    fun `unsupported POST paths return 405`() {
        assertEquals(405, request("POST", "/api/albums").first)
    }

    @Test
    fun `deleting an unknown song returns 404 without touching files`() {
        assertEquals(404, request("DELETE", "/api/songs/999").first)
    }

    private fun get(path: String): Pair<Int, String> = request("GET", path)

    private fun request(method: String, path: String): Pair<Int, String> {
        val connection = URL("http://127.0.0.1:${server.listeningPort}$path")
                .openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 5_000
        connection.readTimeout = 5_000

        return try {
            val code = connection.responseCode
            val stream = if (code >= 400) connection.errorStream else connection.inputStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            code to body
        } finally {
            connection.disconnect()
        }
    }

    private fun song(id: Long, title: String, album: String, artist: String): Audio {
        return Audio().apply {
            this.id = id
            hash = 53_000_000L + id
            name = "song-$id.mp3"
            uri = "content://track/$id"
            this.title = title
            this.album = album
            this.artist = artist
            duration = 180_000L
            size = 5_000_000L
        }
    }
}

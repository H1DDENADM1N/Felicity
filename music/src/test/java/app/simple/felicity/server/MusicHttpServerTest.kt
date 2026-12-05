package app.simple.felicity.server

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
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
import org.robolectric.shadows.ShadowContentResolver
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

    @Test
    fun `deleting a song answers 200 and reports the removal`() {
        val (code, body) = request("DELETE", "/api/songs/1")

        assertEquals(200, code)
        assertTrue("expected the confirmation body, got '$body'", body.contains("Deleted"))
    }

    @Test
    fun `delete leaves the library row to the next media scan`() {
        // The server deletes through the ContentResolver and only evicts its own cache; it never
        // touches the audio table, so the row survives until MediaStore rescans. That is documented
        // behaviour, and pinning it means making the server own the row becomes a decision rather
        // than an accident - the file is gone but the library still lists it.
        assertEquals(200, request("DELETE", "/api/songs/1").first)

        val body = get("/api/songs").second
        assertTrue("the row should still be listed until a scan removes it", body.contains("First Song"))
    }

    @Test
    fun `a non-numeric song id never reaches the delete branch`() {
        // DELETE_REGEX is anchored on digits, so a non-id path segment falls through to 404 instead
        // of being coerced into a lookup.
        assertEquals(404, request("DELETE", "/api/songs/abc").first)
    }

    @Test
    fun `an id that overflows a long is rejected as a bad request`() {
        // Matches the digit regex but cannot be parsed, so the handler must answer 400 rather than
        // treating the wrap-around value as a song id.
        assertEquals(400, request("DELETE", "/api/songs/99999999999999999999").first)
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

/**
 * The destructive branch: a delete the content provider refuses must not be reported as a success,
 * and must not evict the song from the library.
 *
 * Kept in its own class on purpose. It registers a provider in Robolectric's static provider map,
 * and Robolectric does not give us a public way to take it back out; a separate class guarantees
 * the registration cannot leak into [MusicHttpServerTest] and turn its 200 expectations into 500s.
 */
@RunWith(RobolectricTestRunner::class)
class MusicHttpServerDeleteFailureTest {

    private lateinit var context: android.content.Context
    private lateinit var server: MusicHttpServer

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        SharedPreferences.init(context)
        SharedPreferences.getSharedPreferences().edit().clear().commit()

        val dao = AudioDatabase.getInstance(context).audioDao()!!
        kotlinx.coroutines.runBlocking {
            dao.insertBatch(listOf(Audio().apply {
                id = 1
                hash = 53_000_001L
                name = "song-1.mp3"
                uri = "content://track/1"
                title = "First Song"
                album = "Album A"
                artist = "Artist A"
                duration = 180_000L
                size = 5_000_000L
            }))
        }

        @Suppress("DEPRECATION")
        ShadowContentResolver.registerProviderInternal("track", RefusingDeleteProvider)

        server = MusicHttpServer(context, 0, SongStatRepository(context))
        server.start(5_000, false)
    }

    @After
    fun tearDown() {
        server.stop()
    }

    @Test
    fun `a refused delete answers 500 and keeps the song in the library`() {
        val (code, body) = request("DELETE", "/api/songs/1")

        assertEquals(500, code)
        assertTrue("expected the failure body, got '$body'", body.contains("Could not delete file"))
        assertTrue(
                "a failed delete must not remove the song from the library",
                get("/api/songs").second.contains("First Song")
        )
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

    /** Reports "0 rows deleted", which is what a provider does when the file is gone or locked. */
    private object RefusingDeleteProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor? = null

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?
        ): Int = 0
    }
}

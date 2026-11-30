package app.simple.felicity.repository.repositories

import android.content.Context
import android.net.Uri
import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.repository.database.instances.AudioDatabase
import app.simple.felicity.repository.models.Audio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

/**
 * End-to-end import through a real file:// URI: relative paths resolve against the
 * M3U's own directory, library tracks are linked by their stored uri, and missing
 * tracks become unavailable placeholder rows inside the new playlist.
 */
@RunWith(RobolectricTestRunner::class)
class M3uRepositoryImportTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var db: AudioDatabase
    private lateinit var repository: M3uRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        SharedPreferences.init(context)
        SharedPreferences.getSharedPreferences().edit().clear().commit()
        db = AudioDatabase.getInstance(context)
        runBlocking { withContext(Dispatchers.IO) { db.clearAllTables() } }
        repository = M3uRepository(context)
    }

    @Test
    fun `imports relative paths and links library tracks by uri`() = runBlocking {
        val dir = tempFolder.newFolder("music")
        File(dir, "song1.mp3").writeText("x")

        // The importer joins the M3U's parent directory verbatim with the entry.
        val resolvedSong1 = "${dir.absolutePath}/song1.mp3"
        db.audioDao()!!.insertBatch(listOf(Audio().apply {
            id = 1
            hash = 71_001L
            uri = resolvedSong1
            name = "song1.mp3"
            title = "Song 1"
        }))

        val m3u = File(dir, "road.m3u").apply {
            writeText("#EXTM3U\n#PLAYLIST:Road Trip\nsong1.mp3\nmissing.mp3\n")
        }

        val result = repository.importFromUri(Uri.fromFile(m3u)).getOrThrow()

        assertEquals("Road Trip", result.playlistName)
        assertEquals(2, result.totalTracks)
        assertEquals(1, result.foundTracks)

        val playlist = db.playlistDao().getAllPlaylistsPinned().first().single()
        val songs = db.playlistDao().getSongsInPlaylistOrdered(playlist.id).first()
        assertEquals(2, songs.size)
        assertEquals(71_001L, songs[0].hash)

        val ghost = songs[1]
        assertFalse(ghost.isAvailable)
        assertEquals("${dir.absolutePath}/missing.mp3", ghost.uri)
    }

    @Test
    fun `ghost entries use the EXTINF title`() = runBlocking {
        val dir = tempFolder.newFolder("titles")
        val m3u = File(dir, "t.m3u").apply {
            writeText("#EXTINF:42,Ghost Song\nmissing.mp3\n")
        }

        val result = repository.importFromUri(Uri.fromFile(m3u)).getOrThrow()
        assertEquals(1, result.totalTracks)
        assertEquals(0, result.foundTracks)

        val playlist = db.playlistDao().getAllPlaylistsPinned().first().single()
        val ghost = db.playlistDao().getSongsInPlaylistOrdered(playlist.id).first().single()

        assertEquals("Ghost Song", ghost.title)
        assertFalse(ghost.isAvailable)
    }
}

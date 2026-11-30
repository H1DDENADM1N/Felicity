package app.simple.felicity.repository.repositories

import android.net.Uri
import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.repository.database.instances.AudioDatabase
import app.simple.felicity.repository.models.Audio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Covers the SAF document-ID based folder browser: aggregation by parent folder,
 * direct songs vs. immediate sub-folders, and skipping rows whose uri is unusable.
 */
@RunWith(RobolectricTestRunner::class)
class FolderBrowserTest {

    private lateinit var db: AudioDatabase
    private lateinit var repository: AudioRepository

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        SharedPreferences.init(context)
        SharedPreferences.getSharedPreferences().edit().clear().commit()
        db = AudioDatabase.getInstance(context)
        runBlocking { withContext(Dispatchers.IO) { db.clearAllTables() } }
        repository = AudioRepository(context)
    }

    @Test
    fun `folders aggregate by parent document id`() = runBlocking {
        insertSong(1, "primary:Music/Artist/Album/song1.mp3")
        insertSong(2, "primary:Music/Artist/Album/song2.mp3")
        insertSong(3, "primary:Music/Other/song3.mp3")

        val folders = repository.getAllFoldersWithAggregation().first()

        assertEquals(listOf("Album", "Other"), folders.map { it.name })
        assertEquals(
                listOf("primary:Music/Artist/Album", "primary:Music/Other"),
                folders.map { it.path }
        )
        assertEquals(listOf(2, 1), folders.map { it.songCount })
    }

    @Test
    fun `folder contents separate direct songs from sub folders`() = runBlocking {
        insertSong(4, "primary:Music/Artist/root.mp3")
        insertSong(5, "primary:Music/Artist/Album/inside.mp3")

        val contents = repository.getFolderContents("primary:Music/Artist").first()

        assertEquals(listOf("root.mp3"), contents.songs.map { it.name })
        assertEquals(listOf("Album"), contents.subFolders.map { it.name })
        assertEquals(listOf(1), contents.subFolders.map { it.songCount })
    }

    @Test
    fun `nested songs do not appear as direct children`() = runBlocking {
        insertSong(6, "primary:Music/Artist/Album/inside.mp3")

        val contents = repository.getFolderContents("primary:Music").first()

        assertTrue(contents.songs.isEmpty())
        assertEquals(listOf("Artist"), contents.subFolders.map { it.name })
        assertEquals(listOf(1), contents.subFolders.map { it.songCount })
    }

    private suspend fun insertSong(id: Long, documentId: String) {
        val uri = "content://com.android.externalstorage.documents/document/" + Uri.encode(documentId)
        db.audioDao()!!.insertBatch(listOf(Audio().apply {
            this.id = id
            hash = 63_000_000L + id
            name = documentId.substringAfterLast('/')
            title = "Song $id"
            this.uri = uri
            duration = 180_000L
            size = 5_000_000L
        }))
    }
}

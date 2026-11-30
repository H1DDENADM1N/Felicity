package app.simple.felicity.repository.repositories

import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.preferences.LibraryPreferences
import app.simple.felicity.repository.database.instances.AudioDatabase
import app.simple.felicity.repository.models.Audio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Exercises the multi-artist field splitting behind the Artists view: separators split
 * credits into individual artists, while whitelisted stylised names stay whole.
 * Every fixture uses high duration/size so library size filters never drop it.
 */
@RunWith(RobolectricTestRunner::class)
class AudioRepositoryArtistsTest {

    private lateinit var db: AudioDatabase
    private lateinit var repository: AudioRepository

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        SharedPreferences.init(context)
        SharedPreferences.getSharedPreferences().edit().clear().commit()
        db = AudioDatabase.getInstance(context)
        // The singleton database outlives each test; start from an empty library.
        runBlocking { withContext(Dispatchers.IO) { db.clearAllTables() } }
        repository = AudioRepository(context)
    }

    @Test
    fun `artist fields split on common separators`() = runBlocking {
        insertSong(id = 1, artist = "Alpha")
        insertSong(id = 2, artist = "Beta & Gamma")
        insertSong(id = 3, artist = "Beta feat. Delta")

        val names = repository.getAllArtistsWithAggregation().first().map { it.name }

        assertEquals(listOf("Alpha", "Beta", "Delta", "Gamma"), names)
    }

    @Test
    fun `file whitelist keeps stylised names intact`() = runBlocking {
        insertSong(id = 4, artist = "Angus & Julia Stone")
        insertSong(id = 5, artist = "AC/DC")

        val names = repository.getAllArtistsWithAggregation().first().map { it.name }

        assertTrue(names.containsAll(listOf("Angus & Julia Stone", "AC/DC")))
        assertFalse(names.contains("Angus"))
        assertFalse(names.contains("AC"))
    }

    @Test
    fun `user whitelist matches case-insensitively`() = runBlocking {
        LibraryPreferences.addWhitelistedArtist("Earth, Wind & Fire")
        insertSong(id = 6, artist = "earth, wind & fire")

        val names = repository.getAllArtistsWithAggregation().first().map { it.name }

        assertEquals(listOf("earth, wind & fire"), names)
    }

    @Test
    fun `songs with missing or blank artist are skipped`() = runBlocking {
        insertSong(id = 7, artist = null)
        insertSong(id = 8, artist = "   ")

        assertTrue(repository.getAllArtistsWithAggregation().first().isEmpty())
    }

    @Test
    fun `track counts follow the split`() = runBlocking {
        insertSong(id = 9, artist = "Beta & Gamma")
        insertSong(id = 10, artist = "Gamma")

        val byName = repository.getAllArtistsWithAggregation().first().associateBy { it.name }

        assertEquals(1, byName.getValue("Beta").trackCount)
        assertEquals(2, byName.getValue("Gamma").trackCount)
    }

    private suspend fun insertSong(id: Long, artist: String?) {
        db.audioDao()!!.insertBatch(listOf(Audio().apply {
            this.id = id
            hash = 51_000_000L + id
            name = "song-$id.mp3"
            title = "Song $id"
            uri = "content://track/$id"
            album = "Album $id"
            this.artist = artist
            duration = 300_000L
            size = 10_000_000L
        }))
    }
}

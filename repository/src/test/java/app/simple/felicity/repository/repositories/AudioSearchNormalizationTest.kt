package app.simple.felicity.repository.repositories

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
 * The user-facing half of the diacritic search: rows inserted through the repository must be
 * findable from the plain ASCII the user types.
 *
 * This is the contract that matters in practice, and it covers both halves of the chain at
 * once — [AudioRepository.insertAudio] has to write the normalised columns, and the DAO query
 * has to match against them. Fixtures use a high duration/size so the library size filters
 * never drop them.
 */
@RunWith(RobolectricTestRunner::class)
class AudioSearchNormalizationTest {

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
    fun `plain ascii query finds an accented title`() = runBlocking {
        repository.insertAudio(song(id = 1, title = "Björk", artist = "Björk"))

        val titles = repository.searchByTitleFlow("bjork").first().map { it.title }

        assertEquals(listOf("Björk"), titles)
    }

    @Test
    fun `query with the accent finds the accented title too`() = runBlocking {
        repository.insertAudio(song(id = 2, title = "Björk", artist = "Björk"))

        val titles = repository.searchByTitleFlow("Björk").first().map { it.title }

        assertEquals(listOf("Björk"), titles)
    }

    @Test
    fun `plain ascii query finds an accented artist`() = runBlocking {
        repository.insertAudio(song(id = 3, title = "Hoppípolla", artist = "Sigur Rós"))

        val artists = repository.searchByArtistFlow("sigur ros").first().map { it.artist }

        assertEquals(listOf("Sigur Rós"), artists)
    }

    @Test
    fun `artist grouping folds the accent on both sides`() = runBlocking {
        // This one goes through buildArtistSongMap + filterKeys, which compares the split
        // artist name against the folded query independently of the SQL.
        repository.insertAudio(song(id = 4, title = "Jóga", artist = "Sigur Rós"))

        val names = repository.searchArtistsFlow("sigur ros").first().map { it.name }

        assertEquals(listOf("Sigur Rós"), names)
    }

    @Test
    fun `a title that carries no accent is still searchable`() = runBlocking {
        repository.insertAudio(song(id = 5, title = "Plain Title", artist = "Plain Artist"))

        val titles = repository.searchByTitleFlow("plain").first().map { it.title }

        assertEquals(listOf("Plain Title"), titles)
    }

    @Test
    fun `an accented query does not match an unrelated title`() = runBlocking {
        repository.insertAudio(song(id = 6, title = "Björk", artist = "Björk"))
        repository.insertAudio(song(id = 7, title = "Aphex Twin", artist = "Aphex Twin"))

        val titles = repository.searchByTitleFlow("bjork").first().map { it.title }

        assertEquals(listOf("Björk"), titles)
        assertTrue("the unrelated row must not match", "Aphex Twin" !in titles)
    }

    private fun song(id: Long, title: String, artist: String) = Audio().apply {
        this.id = id
        hash = 52_000_000L + id
        name = "song-$id.mp3"
        this.title = title
        uri = "content://track/$id"
        album = "Album $id"
        this.artist = artist
        duration = 300_000L
        size = 10_000_000L
    }
}

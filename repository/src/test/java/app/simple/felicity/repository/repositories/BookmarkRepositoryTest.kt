package app.simple.felicity.repository.repositories

import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.repository.database.instances.AudioDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Exercises the 1-second bookmark resolution rule through the real repository.
 * Each test uses its own audio hash so the shared singleton database does not
 * leak rows between cases.
 */
@RunWith(RobolectricTestRunner::class)
class BookmarkRepositoryTest {

    private lateinit var repository: BookmarkRepository

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        SharedPreferences.init(context)
        SharedPreferences.getSharedPreferences().edit().clear().commit()
        AudioDatabase.getInstance(context)
        repository = BookmarkRepository(context)
    }

    @Test
    fun `bookmarks closer than one second are rejected`() = runBlocking {
        val hash = 42_000_001L

        assertTrue(repository.addBookmark(hash, 1_000))
        assertFalse(repository.addBookmark(hash, 1_500))
        assertFalse(repository.addBookmark(hash, 500))
        assertTrue(repository.addBookmark(hash, 2_000))

        assertEquals(listOf(1_000L, 2_000L), repository.getBookmarksOnce(hash).map { it.timestampMs })
    }

    @Test
    fun `removeBookmarkNear deletes the closest bookmark within the gap`() = runBlocking {
        val hash = 42_000_002L
        repository.addBookmark(hash, 1_000)
        repository.addBookmark(hash, 3_000)

        repository.removeBookmarkNear(hash, 1_200)

        assertEquals(listOf(3_000L), repository.getBookmarksOnce(hash).map { it.timestampMs })
    }

    @Test
    fun `removeBookmarkNear leaves distant bookmarks alone`() = runBlocking {
        val hash = 42_000_003L
        repository.addBookmark(hash, 1_000)

        repository.removeBookmarkNear(hash, 2_500)

        assertEquals(1, repository.getBookmarksOnce(hash).size)
    }

    @Test
    fun `clearBookmarks only affects the given track`() = runBlocking {
        val first = 42_000_004L
        val second = 42_000_005L
        repository.addBookmark(first, 1_000)
        repository.addBookmark(second, 1_000)

        repository.clearBookmarks(first)

        assertTrue(repository.getBookmarksOnce(first).isEmpty())
        assertEquals(1, repository.getBookmarksOnce(second).size)
    }
}

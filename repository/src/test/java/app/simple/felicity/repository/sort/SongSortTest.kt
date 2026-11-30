package app.simple.felicity.repository.sort

import app.simple.felicity.constants.CommonPreferencesConstants
import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.preferences.SongsPreferences
import app.simple.felicity.repository.models.Audio
import app.simple.felicity.repository.sort.SongSort.sorted
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Exercises the real preference wiring behind [SongSort]: the sort mode and direction are
 * read from SharedPreferences, so these tests run under Robolectric on the JVM.
 */
@RunWith(RobolectricTestRunner::class)
class SongSortTest {

    @Before
    fun setUp() {
        SharedPreferences.init(RuntimeEnvironment.getApplication())
        SharedPreferences.getSharedPreferences().edit().clear().commit()
    }

    @Test
    fun `sorts by title ascending ignoring case`() {
        configure(CommonPreferencesConstants.BY_TITLE, CommonPreferencesConstants.ASCENDING)
        val input = listOf(song(title = "banana"), song(title = "Apple"), song(title = "cherry"))

        assertEquals(listOf("Apple", "banana", "cherry"), input.sorted().map { it.title })
    }

    @Test
    fun `sorts by title descending`() {
        configure(CommonPreferencesConstants.BY_TITLE, CommonPreferencesConstants.DESCENDING)
        val input = listOf(song(title = "banana"), song(title = "Apple"), song(title = "cherry"))

        assertEquals(listOf("cherry", "banana", "Apple"), input.sorted().map { it.title })
    }

    @Test
    fun `null titles sort first ascending and last descending`() {
        configure(CommonPreferencesConstants.BY_TITLE, CommonPreferencesConstants.ASCENDING)
        val input = listOf(song(title = "b"), song(title = null), song(title = "a"))

        assertNull(input.sorted().first().title)

        configure(CommonPreferencesConstants.BY_TITLE, CommonPreferencesConstants.DESCENDING)
        assertNull(input.sorted().last().title)
    }

    @Test
    fun `sorts by date added numerically not lexicographically`() {
        configure(CommonPreferencesConstants.BY_DATE_ADDED, CommonPreferencesConstants.ASCENDING)
        val input = listOf(song(dateAdded = 300), song(dateAdded = 100), song(dateAdded = 200))

        assertEquals(listOf(100L, 200L, 300L), input.sorted().map { it.dateAdded })
    }

    @Test
    fun `sorts by duration descending`() {
        configure(CommonPreferencesConstants.BY_DURATION, CommonPreferencesConstants.DESCENDING)
        val input = listOf(song(duration = 1_000), song(duration = 3_000), song(duration = 2_000))

        assertEquals(listOf(3_000L, 2_000L, 1_000L), input.sorted().map { it.duration })
    }

    @Test
    fun `unknown sort mode leaves the order untouched`() {
        configure(sort = 999, style = CommonPreferencesConstants.ASCENDING)
        val input = listOf(song(title = "b"), song(title = "a"))

        assertEquals(listOf("b", "a"), input.sorted().map { it.title })
    }

    private fun configure(sort: Int, style: Int) {
        SongsPreferences.setSongSort(sort)
        SongsPreferences.setSortingStyle(style)
    }

    private fun song(
            title: String? = null,
            dateAdded: Long = 0L,
            duration: Long = 0L
    ): Audio {
        return Audio().apply {
            this.title = title
            this.dateAdded = dateAdded
            this.duration = duration
        }
    }
}

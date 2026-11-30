package app.simple.felicity.repository.sort

import app.simple.felicity.constants.CommonPreferencesConstants
import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.preferences.PagePreferences
import app.simple.felicity.preferences.PlaylistPreferences
import app.simple.felicity.repository.models.Audio
import app.simple.felicity.repository.sort.PageSort.sortedForAlbumPage
import app.simple.felicity.repository.sort.PlaylistSort.sortedPlaylist
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Covers the two remaining preference-driven sort entry points: the playlist panel
 * sort and the per-page sort, including its numeric track-number comparison.
 */
@RunWith(RobolectricTestRunner::class)
class SortPreferencesTest {

    @Before
    fun setUp() {
        SharedPreferences.init(RuntimeEnvironment.getApplication())
        SharedPreferences.getSharedPreferences().edit().clear().commit()
    }

    @Test
    fun `playlist songs sort by date added`() {
        PlaylistPreferences.setSongSort(CommonPreferencesConstants.BY_DATE_ADDED)
        PlaylistPreferences.setSortingStyle(CommonPreferencesConstants.ASCENDING)
        val songs = listOf(song(1, dateAdded = 300), song(2, dateAdded = 100), song(3, dateAdded = 200))

        assertEquals(listOf(100L, 200L, 300L), songs.sortedPlaylist().map { it.dateAdded })
    }

    @Test
    fun `playlist songs sort by title descending`() {
        PlaylistPreferences.setSongSort(CommonPreferencesConstants.BY_TITLE)
        PlaylistPreferences.setSortingStyle(CommonPreferencesConstants.DESCENDING)
        val songs = listOf(song(1, title = "banana"), song(2, title = "Apple"), song(3, title = "cherry"))

        assertEquals(listOf("cherry", "banana", "Apple"), songs.sortedPlaylist().map { it.title })
    }

    @Test
    fun `unknown playlist sort keeps the incoming order`() {
        PlaylistPreferences.setSongSort(999)
        val songs = listOf(song(1, title = "b"), song(2, title = "a"))

        assertEquals(listOf("b", "a"), songs.sortedPlaylist().map { it.title })
    }

    @Test
    fun `album page sorts by title`() {
        PagePreferences.setAlbumSort(CommonPreferencesConstants.BY_TITLE)
        PagePreferences.setAlbumOrder(CommonPreferencesConstants.ASCENDING)
        val songs = listOf(song(1, title = "b"), song(2, title = "a"), song(3, title = "c"))

        assertEquals(listOf("a", "b", "c"), songs.sortedForAlbumPage().map { it.title })
    }

    @Test
    fun `page sort compares track numbers numerically`() {
        PagePreferences.setAlbumSort(CommonPreferencesConstants.BY_TRACK_NUMBER)
        PagePreferences.setAlbumOrder(CommonPreferencesConstants.ASCENDING)
        val songs = listOf(
                song(1, trackNumber = "10/20"),
                song(2, trackNumber = "2/12"),
                song(3, trackNumber = "1")
        )

        assertEquals(listOf("1", "2/12", "10/20"), songs.sortedForAlbumPage().map { it.trackNumber })
    }

    @Test
    fun `missing or malformed track numbers sort last`() {
        PagePreferences.setAlbumSort(CommonPreferencesConstants.BY_TRACK_NUMBER)
        PagePreferences.setAlbumOrder(CommonPreferencesConstants.ASCENDING)
        val songs = listOf(
                song(1, trackNumber = null),
                song(2, trackNumber = "10/20"),
                song(3, trackNumber = "not-a-number"),
                song(4, trackNumber = "2/12")
        )

        assertEquals(listOf("2/12", "10/20", null, "not-a-number"), songs.sortedForAlbumPage().map { it.trackNumber })
    }

    @Test
    fun `unknown page sort keeps the incoming order`() {
        PagePreferences.setAlbumSort(999)
        val songs = listOf(song(1, title = "b"), song(2, title = "a"))

        assertEquals(listOf("b", "a"), songs.sortedForAlbumPage().map { it.title })
    }

    private fun song(
            id: Long,
            title: String = "Song $id",
            dateAdded: Long = 0L,
            trackNumber: String? = null
    ): Audio {
        return Audio().apply {
            this.id = id
            hash = 52_000_000L + id
            name = "song-$id.mp3"
            uri = "content://track/$id"
            this.title = title
            this.dateAdded = dateAdded
            this.trackNumber = trackNumber
        }
    }
}

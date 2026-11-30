package app.simple.felicity.repository.sort

import app.simple.felicity.constants.CommonPreferencesConstants
import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.preferences.FolderHierarchyPreferences
import app.simple.felicity.repository.models.Audio
import app.simple.felicity.repository.models.Folder
import app.simple.felicity.repository.sort.FolderHierarchySort.sortedHierarchy
import app.simple.felicity.repository.sort.FolderHierarchySort.sortedHierarchySongs
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FolderHierarchySortTest {

    @Before
    fun setUp() {
        SharedPreferences.init(RuntimeEnvironment.getApplication())
        SharedPreferences.getSharedPreferences().edit().clear().commit()
    }

    @Test
    fun `folders sort by name ascending ignoring case`() {
        configure(CommonPreferencesConstants.BY_NAME, CommonPreferencesConstants.ASCENDING)
        val folders = listOf(folder("zeta"), folder("Alpha"), folder("beta"))

        assertEquals(listOf("Alpha", "beta", "zeta"), folders.sortedHierarchy().map { it.name })
    }

    @Test
    fun `folders sort by name descending`() {
        configure(CommonPreferencesConstants.BY_NAME, CommonPreferencesConstants.DESCENDING)
        val folders = listOf(folder("zeta"), folder("Alpha"), folder("beta"))

        assertEquals(listOf("zeta", "beta", "Alpha"), folders.sortedHierarchy().map { it.name })
    }

    @Test
    fun `folders sort by song count`() {
        configure(CommonPreferencesConstants.BY_NUMBER_OF_SONGS, CommonPreferencesConstants.ASCENDING)
        val folders = listOf(folder("a", songs = 30), folder("b", songs = 10), folder("c", songs = 20))

        assertEquals(listOf("b", "c", "a"), folders.sortedHierarchy().map { it.name })
    }

    @Test
    fun `folders sort by path`() {
        configure(CommonPreferencesConstants.BY_PATH, CommonPreferencesConstants.DESCENDING)
        val folders = listOf(
                folder("x", path = "/Music/a"),
                folder("y", path = "/Music/z"),
                folder("z", path = "/Music/m")
        )

        assertEquals(listOf("/Music/z", "/Music/m", "/Music/a"), folders.sortedHierarchy().map { it.path })
    }

    @Test
    fun `unknown folder style keeps the incoming order`() {
        configure(sort = 999, order = CommonPreferencesConstants.ASCENDING)
        val folders = listOf(folder("b"), folder("a"))

        assertEquals(listOf("b", "a"), folders.sortedHierarchy().map { it.name })
    }

    @Test
    fun `songs sort by title when style is name`() {
        configure(CommonPreferencesConstants.BY_NAME, CommonPreferencesConstants.ASCENDING)
        val songs = listOf(song(title = "banana"), song(title = "Apple"), song(title = null))

        // Null titles are treated as empty strings, so they sort first.
        assertEquals(listOf(null, "Apple", "banana"), songs.sortedHierarchySongs().map { it.title })
    }

    @Test
    fun `songs sort by uri when style is path`() {
        configure(CommonPreferencesConstants.BY_PATH, CommonPreferencesConstants.ASCENDING)
        val songs = listOf(
                song(title = "b", uri = "content://track/b"),
                song(title = "a", uri = "content://track/c"),
                song(title = "c", uri = "content://track/a")
        )

        // Sorted by uri: .../a (title c), .../b (title b), .../c (title a).
        assertEquals(listOf("c", "b", "a"), songs.sortedHierarchySongs().map { it.title })
    }

    @Test
    fun `song count style still orders songs by title`() {
        configure(CommonPreferencesConstants.BY_NUMBER_OF_SONGS, CommonPreferencesConstants.ASCENDING)
        val songs = listOf(song(title = "b"), song(title = "a"))

        assertEquals(listOf("a", "b"), songs.sortedHierarchySongs().map { it.title })
    }

    private fun configure(sort: Int, order: Int) {
        FolderHierarchyPreferences.setSortStyle(sort)
        FolderHierarchyPreferences.setSortOrder(order)
    }

    private fun folder(name: String, path: String = "/Music/$name", songs: Int = 0) =
            Folder(id = name.hashCode().toLong(), path = path, name = name, songPaths = emptyList(), songCount = songs)

    private fun song(title: String?, uri: String = "content://track/$title") =
            Audio().apply {
                this.title = title
                this.uri = uri
            }
}

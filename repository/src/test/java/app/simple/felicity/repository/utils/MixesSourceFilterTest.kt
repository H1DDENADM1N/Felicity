package app.simple.felicity.repository.utils

import android.net.Uri
import android.os.Environment
import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.preferences.LibraryPreferences
import app.simple.felicity.repository.models.Audio
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Covers the folder blacklist that keeps whole trees out of the auto-generated mixes:
 * subtree matching with a path boundary, provider scoping, and the filesystem fallback
 * for rows that only carry a path.
 */
@RunWith(RobolectricTestRunner::class)
class MixesSourceFilterTest {

    private val authority = "com.android.externalstorage.documents"

    @Before
    fun setUp() {
        SharedPreferences.init(RuntimeEnvironment.getApplication())
        SharedPreferences.getSharedPreferences().edit().clear().commit()
    }

    @Test
    fun `empty blacklist keeps everything`() {
        val filter = MixesSourceFilter.fromPreferences()

        assertTrue(filter.isEmpty())
        assertFalse(filter.isExcluded(audio(safUri("primary:Music/A/song.mp3"))))
    }

    @Test
    fun `exact folder and its subtree are excluded`() {
        val filter = filterExcluding("primary:Music/A")

        assertTrue(filter.isExcluded(audio(safUri("primary:Music/A/song.mp3"))))
        assertTrue(filter.isExcluded(audio(safUri("primary:Music/A/Sub/song.mp3"))))
    }

    @Test
    fun `sibling folder sharing a prefix is kept`() {
        val filter = filterExcluding("primary:Music/A")

        assertFalse(filter.isExcluded(audio(safUri("primary:Music/AB/song.mp3"))))
        assertFalse(filter.isExcluded(audio(safUri("primary:Music/B/song.mp3"))))
    }

    @Test
    fun `same document id under another provider is kept`() {
        val filter = filterExcluding("primary:Music/A")

        val otherAuthority = "content://com.example.provider/document/" + Uri.encode("primary:Music/A/song.mp3")
        assertFalse(filter.isExcluded(audio(otherAuthority)))
    }

    @Test
    fun `legacy rows follow the filesystem fallback`() {
        val root = Environment.getExternalStorageDirectory().absolutePath
        val filter = filterExcluding("primary:Music/A")

        assertTrue(filter.isExcluded(audio("file:///legacy", path = "$root/Music/A/song.mp3")))
        assertFalse(filter.isExcluded(audio("file:///legacy", path = "$root/Music/AB/song.mp3")))
        assertFalse(filter.isExcluded(audio("file:///legacy", path = null)))
    }

    @Test
    fun `malformed blacklist entries are ignored`() {
        LibraryPreferences.setMixesFolderBlacklist(setOf("not a uri"))

        assertTrue(MixesSourceFilter.fromPreferences().isEmpty())
    }

    private fun filterExcluding(documentId: String): MixesSourceFilter {
        // Mirrors DocumentsContract.buildDocumentUriUsingTree: /tree/<id>/document/<id>.
        val encoded = Uri.encode(documentId)
        LibraryPreferences.setMixesFolderBlacklist(setOf(
                "content://$authority/tree/$encoded/document/$encoded"
        ))
        return MixesSourceFilter.fromPreferences()
    }

    private fun safUri(documentId: String) = "content://$authority/document/" + Uri.encode(documentId)

    private fun audio(uri: String, path: String? = null) = Audio().apply {
        this.uri = uri
        this.path = path
        name = "song.mp3"
        title = "Song"
    }
}

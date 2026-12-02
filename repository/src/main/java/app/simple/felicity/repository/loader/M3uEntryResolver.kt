package app.simple.felicity.repository.loader

import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.net.toUri
import app.simple.felicity.repository.models.Audio
import java.text.Normalizer

private const val TAG = "M3uTrackIndex"

/**
 * Extracts the SAF document ID from a content URI string, returning null for anything
 * that is not a proper SAF document URI so callers never crash on foreign URIs.
 *
 * @param uri The URI string stored in [Audio.uri] or used as a playlist file key.
 * @return The document ID (e.g. `primary:Music/song.mp3`), or null.
 */
internal fun safDocumentId(uri: String?): String? {
    if (uri.isNullOrBlank()) return null
    return runCatching { DocumentsContract.getDocumentId(uri.toUri()) }.getOrNull()
}

/**
 * Folds a path into the form used for matching: composed (NFC) and lowercase.
 *
 * <p>Both halves matter. macOS writes playlist entries with decomposed accents
 * (`e` + U+0301) while Android storage reports the composed form (`é`, U+00E9), so an
 * accented filename would otherwise never match its own file — exactly how the old
 * loader ended up inventing ghost rows for tracks that were sitting right there.</p>
 *
 * Module-visible so the fold can be unit tested directly.
 */
internal fun String.matchKey(): String =
        Normalizer.normalize(this, Normalizer.Form.NFC).lowercase()

/**
 * One indexed row plus the lowercase spelling of its raw filename. When two files
 * only differ by Unicode form, [matchKey] folds them onto one bucket; keeping the raw
 * spelling lets an identically spelled entry pick the right one instead of silently
 * losing a track.
 */
internal data class IndexedAudio(val audio: Audio, val rawFilename: String)

/**
 * Snapshot of the audio table used to match M3U entries to library rows.
 *
 * <p>Built once per M3U processing run so a playlist with hundreds of entries does not
 * re-query the database for every line. Both tables are keyed by the SAF document ID,
 * which is the only stable identity a track has across rescans.</p>
 *
 * @author Hamza417
 */
internal class M3uTrackIndex(
        private val byDirAndName: Map<String, Map<String, List<IndexedAudio>>>,
        private val byFilename: Map<String, List<IndexedAudio>>
) {

    /** Number of distinct parent folders represented in the index. */
    val directoryCount: Int get() = byDirAndName.size

    /**
     * Tries to match one M3U entry to a library row.
     *
     * <p>The lookup runs through three strategies in order of reliability:</p>
     *
     * 1. **Same-directory match** — the filename is looked up in the exact SAF parent folder
     *    that contains the M3U file. This covers the vast majority of real playlists where
     *    every track sits right next to the playlist file.
     *
     * 2. **Relative sub-path match** — if the entry looks like `SubFolder/song.mp3`, the
     *    sub-folder is appended to the M3U's parent doc ID and we check that folder.
     *
     * 3. **Filename-anywhere match** — the filename is looked up across the entire library
     *    regardless of which folder the file lives in. This is the widest net and catches
     *    absolute paths from other devices or tracks that moved folders.
     *
     * <p>Windows-style backslashes are normalized before matching, which is common when
     * playlists are authored on a PC. Accents are folded to NFC on both sides, so a
     * decomposed entry still finds the composed name the storage layer reports. When a
     * normalized key holds more than one row, [pickAudio] prefers the file whose original
     * spelling matches the entry.</p>
     *
     * @param entryPath      Raw path from the M3U entry, e.g. `Rock\song.mp3`.
     * @param m3uParentDocId SAF document ID of the folder containing the M3U file.
     * @return The matched [Audio], or null when nothing in the library fits the entry.
     */
    fun resolve(entryPath: String, m3uParentDocId: String?): Audio? =
            resolveWithKey(entryPath, m3uParentDocId?.matchKey())

    /**
     * Same lookup as [resolve] but with the parent document ID already folded. The loader
     * resolves hundreds of entries against one parent, so it folds once per playlist
     * instead of once per entry; the resulting key is identical.
     *
     * @param entryPath  Raw path from the M3U entry.
     * @param parentKey  NFC-normalized, lowercased parent document ID, or null.
     */
    fun resolveWithKey(entryPath: String, parentKey: String?): Audio? {
        val normalized = entryPath.replace('\\', '/')
        val filename = normalized.substringAfterLast('/').matchKey()
        if (filename.isEmpty()) return null

        // Match against the raw spelling before falling back to any equivalent row.
        val rawFilename = normalized.substringAfterLast('/').lowercase()

        // Strategy 1 — same directory as the M3U file itself.
        if (parentKey != null) {
            pickAudio(byDirAndName[parentKey]?.get(filename), rawFilename)?.let { return it }
        }

        // Strategy 2 — relative path with a sub-folder segment, e.g. "Rock/song.mp3".
        // The parent is already normalized, so only the sub-folder needs folding.
        if (parentKey != null && !normalized.startsWith('/') && normalized.contains('/')) {
            val relativeDir = normalized.substringBeforeLast('/')
            val resolvedParent = "$parentKey/${relativeDir.matchKey()}"
            pickAudio(byDirAndName[resolvedParent]?.get(filename), rawFilename)?.let { return it }
        }

        // Strategy 3 — filename match anywhere in the library, ignoring directory.
        return pickAudio(byFilename[filename], rawFilename)
    }

    /**
     * Resolves a normalized-key bucket, preferring the row whose original spelling
     * matches the entry. A single candidate is taken as-is; the first indexed row is
     * the fallback when several rows are equivalent and none matches exactly.
     */
    private fun pickAudio(candidates: List<IndexedAudio>?, rawFilename: String): Audio? {
        if (candidates.isNullOrEmpty()) return null
        if (candidates.size == 1) return candidates.first().audio
        return candidates.firstOrNull { it.rawFilename == rawFilename }?.audio
                ?: candidates.first().audio
    }

    companion object {

        /**
         * Builds both lookup tables in a single pass over the audio rows.
         *
         * <p>Rows without a SAF document ID are skipped: they can never be matched by a
         * playlist entry, so keeping them would only waste memory.</p>
         */
        fun build(audios: List<Audio>): M3uTrackIndex {
            val byDirAndName = HashMap<String, HashMap<String, MutableList<IndexedAudio>>>()
            val byFilename = HashMap<String, MutableList<IndexedAudio>>()

            for (audio in audios) {
                val documentId = safDocumentId(audio.uri) ?: continue
                val rawFilename = documentId.substringAfterLast('/')
                if (rawFilename.isEmpty()) continue

                val parentKey = documentId.substringBeforeLast('/', missingDelimiterValue = "").matchKey()
                val filenameKey = rawFilename.matchKey()
                val indexed = IndexedAudio(audio, rawFilename.lowercase())

                val inDir = byDirAndName.getOrPut(parentKey) { HashMap() }
                val bucket = inDir.getOrPut(filenameKey) { mutableListOf() }
                if (bucket.isNotEmpty()) {
                    Log.w(TAG, "Filename collision in '$parentKey': '$filenameKey' matches " +
                            "another row — exact spelling will be preferred.")
                }
                bucket.add(indexed)
                byFilename.getOrPut(filenameKey) { mutableListOf() }.add(indexed)
            }

            return M3uTrackIndex(byDirAndName, byFilename)
        }
    }
}

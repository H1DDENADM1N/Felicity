package app.simple.felicity.repository.loader

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.core.net.toUri
import app.simple.felicity.core.m3u.M3uParser
import app.simple.felicity.repository.database.instances.AudioDatabase
import app.simple.felicity.repository.models.Playlist
import app.simple.felicity.repository.models.PlaylistSongCrossRef
import app.simple.felicity.repository.scanners.AudioScanner
import app.simple.felicity.repository.scanners.SAFFile
import app.simple.felicity.shared.utils.ProcessUtils.checkNotMainThread
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Scans every SAF tree the user has granted for M3U playlist files, then keeps
 * the local Room database in sync with whatever it finds.
 *
 * <p>The matching strategy mirrors how [AudioRepository.getFolderContents] works —
 * everything is done through SAF document IDs extracted from the content URIs already
 * stored in the database. No extra MediaStore queries, no POSIX path gymnastics.</p>
 *
 * <p>On every run the loader does three things:</p>
 * <ol>
 *   <li>Creates a new playlist row for every M3U file that has no row yet.</li>
 *   <li>Refreshes the song links of any M3U playlist whose source file has changed
 *       since the last scan (detected via last-modified timestamp).</li>
 *   <li>Deletes playlist rows whose M3U source file has disappeared from storage.</li>
 * </ol>
 *
 * @author Hamza417
 */
@Singleton
@WorkerThread
class PlaylistDatabaseLoader @Inject constructor(private val context: Context) {

    companion object {
        private const val TAG = "PlaylistDatabaseLoader"
    }

    private val audioDatabase: AudioDatabase by lazy {
        AudioDatabase.getInstance(context)
    }

    /**
     * Entry point — called by [AudioDatabaseService] right after the audio scan finishes
     * so every track referenced by M3U files is guaranteed to be in the database already.
     */
    suspend fun processM3uFiles() {
        checkNotMainThread()

        val startTime = System.currentTimeMillis()
        Log.d(TAG, "Starting M3U playlist processing...")

        val treeUriStrings = context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri.toString() }

        val playlistDao = audioDatabase.playlistDao()
        val audioDao = audioDatabase.audioDao() ?: run {
            Log.e(TAG, "AudioDao is unavailable — skipping M3U processing.")
            return
        }

        // Collect every M3U file from all granted SAF trees.
        val m3uFiles = mutableListOf<SAFFile>()
        val scanner = AudioScanner()
        for (uriStr in treeUriStrings) {
            val found = scanner.getM3uFiles(context, uriStr.toUri())
            Log.d(TAG, "Found ${found.size} M3U file(s) in $uriStr")
            m3uFiles.addAll(found)
        }

        val existingPlaylists = playlistDao.getAllM3uPlaylists()
        val existingByKey = existingPlaylists.associateBy { it.m3uFilePath ?: "" }

        // Find which M3U files actually need to be parsed (new or modified)
        val filesToProcess = m3uFiles.filter { m3uFile ->
            val uriKey = m3uFile.uri.toString()
            val existing = existingByKey[uriKey]
            existing == null || existing.dateModified < m3uFile.lastModified
        }

        val visitedKeys = m3uFiles.map { it.uri.toString() }.toSet()
        val stalePlaylists = existingPlaylists.filter {
            it.m3uFilePath != null && it.m3uFilePath !in visitedKeys
        }

        if (filesToProcess.isEmpty() && stalePlaylists.isEmpty()) {
            Log.d(TAG, "M3U processing done in ${(System.currentTimeMillis() - startTime) / 1000}s — " +
                    "No playlists to update or delete.")
            return
        }

        // Pull every audio row once and build two lookup tables from their SAF document IDs.
        // This is only done if we actually have M3U files to process, saving a massive DB query
        // and map allocation step when the library hasn't changed.
        val trackIndex = if (filesToProcess.isNotEmpty()) {
            val allAudio = audioDao.getAllAudioListAll()
            M3uTrackIndex.build(allAudio).also {
                Log.d(TAG, "Built lookup index: ${allAudio.size} rows, " +
                        "${it.directoryCount} unique parent directories.")
            }
        } else {
            M3uTrackIndex.build(emptyList())
        }

        for ((uri, name, _, lastModified) in filesToProcess) {
            // Open the M3U text through the ContentResolver — SAF-safe, no file descriptor
            // tricks needed, just a plain input stream from the content URI.
            val content = readM3uContent(uri) ?: continue
            importM3uFile(uri, name, lastModified, content, trackIndex)
        }

        // Remove playlist rows whose M3U source file no longer exists anywhere on storage.
        stalePlaylists.forEach {
            Log.d(TAG, "Removing stale playlist '${it.name}' (gone: ${it.m3uFilePath})")
            playlistDao.deletePlaylist(it)
        }

        Log.d(TAG, "M3U processing done in ${(System.currentTimeMillis() - startTime) / 1000}s — " +
                "${filesToProcess.size} file(s) processed, ${stalePlaylists.size} stale playlist(s) removed.")
    }

    /**
     * Imports (or refreshes) a single M3U file into the database.
     *
     * <p>Kept at module visibility, with the file content passed in, so the import semantics
     * — entry matching, refreshing an existing row, and dropping a playlist whose entries no
     * longer resolve — can be exercised without a granted SAF tree.</p>
     *
     * @param uri          Content URI of the M3U file; doubles as the playlist identity.
     * @param name         Display name of the M3U file, used when the file carries no title.
     * @param lastModified Last-modified timestamp of the M3U file on storage.
     * @param content      Raw text of the M3U file.
     * @param trackIndex   Library lookup tables built by [M3uTrackIndex.build].
     */
    internal suspend fun importM3uFile(
            uri: Uri,
            name: String,
            lastModified: Long,
            content: String,
            trackIndex: M3uTrackIndex
    ) {
        val uriKey = uri.toString()
        val playlistDao = audioDatabase.playlistDao()
        val existing = playlistDao.getM3uPlaylistByFilePath(uriKey)

        val parsed = M3uParser.parse(content)
        val playlistName = parsed.name?.takeIf { it.isNotBlank() }
            ?: name.substringBeforeLast('.').ifBlank { "Unnamed Playlist" }

        // Extract the SAF document ID of the M3U file and strip its filename to get the
        // parent directory document ID. Track entries that are bare filenames or relative
        // paths will be resolved against this parent directory first.
        // E.g. "primary:Music/Playlists/mix.m3u" → parent is "primary:Music/Playlists"
        val m3uParentDocId = safDocumentId(uriKey)?.substringBeforeLast('/', missingDelimiterValue = "")
        // Folded once per playlist rather than once per entry — normalization is not free
        // on a 1500-entry playlist and every line probes the same parent folder.
        val m3uParentKey = m3uParentDocId?.matchKey()
        Log.d(TAG, "Processing '$name' (parent doc: '$m3uParentDocId')")

        val playlistId: Long = if (existing == null) {
            playlistDao.insertPlaylist(
                    Playlist(
                            name = playlistName,
                            isM3UPlaylist = true,
                            m3uFilePath = uriKey,
                            dateCreated = System.currentTimeMillis(),
                            dateModified = lastModified
                    )
            ).also { Log.d(TAG, "Created playlist '$playlistName' id=$it") }
        } else {
            playlistDao.removeAllSongsFromPlaylist(existing.id)
            playlistDao.updatePlaylist(existing.copy(
                    name = playlistName,
                    dateModified = lastModified
            ))
            Log.d(TAG, "Refreshing playlist '$playlistName' id=${existing.id}")
            existing.id
        }

        val crossRefs = mutableListOf<PlaylistSongCrossRef>()

        for ((position, entry) in parsed.entries.withIndex()) {
            val resolved = trackIndex.resolveWithKey(entry.path, m3uParentKey)

            if (resolved == null) {
                Log.w(TAG, "  ✗ No match for '${entry.path}' — skipping.")
                continue
            }

            Log.d(TAG, "  ✓ '${entry.path}' → '${safDocumentId(resolved.uri)}'")
            crossRefs.add(PlaylistSongCrossRef(playlistId, resolved.hash, position))
        }

        if (crossRefs.isEmpty()) {
            Log.d(TAG, "Skipping empty playlist '$playlistName' (no songs found)")
            // The row was already inserted/updated above, so drop it again — an M3U whose
            // tracks are all gone should not linger as an empty playlist in the library.
            if (existing != null) {
                playlistDao.deletePlaylist(existing)
            } else {
                playlistDao.deletePlaylist(Playlist(
                    id = playlistId,
                    name = playlistName,
                    isM3UPlaylist = true,
                    m3uFilePath = uriKey,
                    dateCreated = System.currentTimeMillis(),
                    dateModified = lastModified
                ))
            }
        } else {
            playlistDao.addSongsToPlaylist(crossRefs)
            Log.d(TAG, "Linked ${crossRefs.size} track(s) to '$playlistName'")
        }
    }

    /**
     * Reads the raw text of an M3U file through the ContentResolver, returning null
     * (and logging) when the document cannot be opened.
     */
    private fun readM3uContent(uri: Uri): String? {
        return runCatching {
            context.contentResolver.openInputStream(uri)
                ?.bufferedReader(Charsets.UTF_8)
                ?.readText()
        }.getOrNull() ?: run {
            Log.e(TAG, "Could not read M3U file: $uri")
            null
        }
    }
}

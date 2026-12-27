package app.simple.felicity.repository.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import app.simple.felicity.repository.database.instances.AudioDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

/**
 * Exercises the real v24 → v25 → v26 → v27 migration chain from the exported schemas,
 * covering every schema variant this fork must accept:
 *
 * - a fork version 25 database (page progress table present, no upstream stats columns);
 * - an upstream version 24 database (normalized columns only, no page progress);
 * - an upstream version 25 database (playDates + totalPlayDuration, no page progress).
 *
 * The final database must match the exported version 27 schema, which Room validates on
 * open; any drift throws instead of silently falling back to destructive migration.
 */
@RunWith(RobolectricTestRunner::class)
class AudioDatabaseUpstreamMigrationTest {

    private val databaseName = "m.db"
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(databaseName)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(databaseName)
    }

    @Test
    fun `fork25 to 27 keeps page progress and stats`() {
        createDatabase(version = 25, tables = tablesFromSchema(25)) { db ->
            db.execSQL(
                    "INSERT INTO song_stats (audioHash, lastPlayed, playCount, skipCount, replayCount) " +
                            "VALUES (111, 5000, 3, 1, 2)"
            )
            db.execSQL(
                    "INSERT INTO page_playback_progress (page_key, audio_hash, position_ms, updated_at) " +
                            "VALUES ('page:songs', 111, 1234, 999999)"
            )
            db.execSQL(
                    "INSERT INTO playback_state (id, current_index, position_ms, shuffle, repeatMode, " +
                            "updatedAt, current_hash, active_queue_id, origin_page_key) " +
                            "VALUES (1, 0, 0, 0, 0, 1, 111, 0, 'page:songs')"
            )
        }

        withMigratedDatabase { db ->
            val stat = runBlocking { db.songStatDao().getStatByHash(111) }!!
            assertEquals(5000L, stat.lastPlayed)
            assertEquals(3, stat.playCount)
            assertEquals(1, stat.skipCount)
            assertEquals(2, stat.replayCount)
            assertEquals(0L, stat.totalPlayDuration)
            assertEquals(0, stat.completeCount)
            assertEquals(5000L, stat.firstPlayed)
            assertEquals(0L, stat.lastSkipped)
            assertTrue(runBlocking { db.songStatDao().getPlayHistoryByHash(111) }.isEmpty())

            rawSingleValue(db, "SELECT position_ms FROM page_playback_progress WHERE page_key = 'page:songs'")?.let {
                assertEquals(1234L, it)
            }
            assertEquals("page:songs", rawSingleValue(db, "SELECT origin_page_key FROM playback_state WHERE id = 1"))
        }

        assertMigratedToVersion27()
    }

    @Test
    fun `upstream24 to 27 adds fork schema`() {
        createDatabase(version = 24, tables = tablesFromSchema(24)) { db ->
            db.execSQL(
                    "INSERT INTO song_stats (audioHash, lastPlayed, playCount, skipCount, replayCount) " +
                            "VALUES (222, 9000, 4, 2, 1)"
            )
        }

        withMigratedDatabase { db ->
            val stat = runBlocking { db.songStatDao().getStatByHash(222) }!!
            assertEquals(4, stat.playCount)
            assertEquals(2, stat.skipCount)
            assertEquals(1, stat.replayCount)
            assertEquals(0L, stat.totalPlayDuration)
            assertEquals(9000L, stat.firstPlayed)
            assertEquals(0L, stat.lastSkipped)
            assertTrue(runBlocking { db.songStatDao().getPlayHistoryByHash(222) }.isEmpty())

            val sqlite = db.openHelper.readableDatabase
            assertTrue(tableExists(sqlite, "page_playback_progress"))
            assertTrue(columnExists(sqlite, "playback_state", "origin_page_key"))
        }

        assertMigratedToVersion27()
    }

    @Test
    fun `upstream25 to 27 backfills play history`() {
        createDatabase(version = 25, tables = upstream25Tables()) { db ->
            db.execSQL(
                    "INSERT INTO song_stats (audioHash, lastPlayed, playCount, skipCount, replayCount, playDates, totalPlayDuration) " +
                            "VALUES (333, 9000, 4, 2, 1, '3000,1000,2000', 123456)"
            )
            db.execSQL(
                    "INSERT INTO song_stats (audioHash, lastPlayed, playCount, skipCount, replayCount, playDates, totalPlayDuration) " +
                            "VALUES (334, 0, 1, 0, 0, '', 0)"
            )
        }

        withMigratedDatabase { db ->
            val stat = runBlocking { db.songStatDao().getStatByHash(333) }!!
            assertEquals(4, stat.playCount)
            assertEquals(2, stat.skipCount)
            assertEquals(1, stat.replayCount)
            assertEquals(123456L, stat.totalPlayDuration)
            assertEquals(0, stat.completeCount)
            assertEquals(1000L, stat.firstPlayed)
            assertEquals(0L, stat.lastSkipped)

            val history = runBlocking { db.songStatDao().getPlayHistoryByHash(333) }
            assertEquals(listOf(3000L, 2000L, 1000L), history.map { it.timestamp })
            assertTrue(history.all { it.audioHash == 333L && it.durationMs == 0L && !it.completed })

            val emptyStat = runBlocking { db.songStatDao().getStatByHash(334) }!!
            assertEquals(0L, emptyStat.firstPlayed)
            assertTrue(runBlocking { db.songStatDao().getPlayHistoryByHash(334) }.isEmpty())
        }

        assertMigratedToVersion27()
    }

    private fun upstream25Tables(): List<TableSpec> {
        return tablesFromSchema(25).mapNotNull { table ->
            when (table.tableName) {
                "page_playback_progress" -> null
                "playback_state" -> table.copy(
                        createSql = table.createSql.replace(", `origin_page_key` TEXT NOT NULL DEFAULT ''", "")
                )
                "song_stats" -> table.copy(
                        createSql = "CREATE TABLE IF NOT EXISTS `\${TABLE_NAME}` (" +
                                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                                "`audioHash` INTEGER NOT NULL, `lastPlayed` INTEGER NOT NULL, " +
                                "`playCount` INTEGER NOT NULL, `skipCount` INTEGER NOT NULL, " +
                                "`replayCount` INTEGER NOT NULL, `playDates` TEXT NOT NULL, " +
                                "`totalPlayDuration` INTEGER NOT NULL)"
                )
                else -> table
            }
        }
    }

    private fun withMigratedDatabase(block: (AudioDatabase) -> Unit) {
        val db = Room.databaseBuilder(context, AudioDatabase::class.java, databaseName)
                .addMigrations(*AudioDatabase.MIGRATIONS)
                .allowMainThreadQueries()
                .build()
        try {
            block(db)
        } finally {
            db.close()
        }
    }

    private fun assertMigratedToVersion27() {
        val expectedHash = schemaJson(27).getString("identityHash")
        SQLiteDatabase.openDatabase(context.getDatabasePath(databaseName).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("PRAGMA user_version", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(27, cursor.getInt(0))
            }
            db.rawQuery("SELECT identity_hash FROM room_master_table WHERE id = 42", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(expectedHash, cursor.getString(0))
            }
        }
    }

    private fun rawSingleValue(db: AudioDatabase, sql: String): Any? {
        db.openHelper.readableDatabase.query(sql).use { cursor ->
            return if (cursor.moveToFirst()) {
                when (cursor.getType(0)) {
                    android.database.Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(0)
                    android.database.Cursor.FIELD_TYPE_STRING -> cursor.getString(0)
                    else -> null
                }
            } else {
                null
            }
        }
    }

    private fun tableExists(db: androidx.sqlite.db.SupportSQLiteDatabase, table: String): Boolean {
        db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table)).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    private fun columnExists(db: androidx.sqlite.db.SupportSQLiteDatabase, table: String, column: String): Boolean {
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) {
                if (cursor.getString(nameIndex) == column) return true
            }
        }
        return false
    }

    private data class TableSpec(val tableName: String, val createSql: String, val indices: List<String>)

    private fun tablesFromSchema(version: Int): List<TableSpec> {
        val entities = schemaJson(version).getJSONArray("entities")
        return (0 until entities.length()).map { i ->
            val entity = entities.getJSONObject(i)
            val indices = entity.optJSONArray("indices")
            TableSpec(
                    tableName = entity.getString("tableName"),
                    createSql = entity.getString("createSql"),
                    indices = if (indices == null) emptyList() else (0 until indices.length()).map { j ->
                        indices.getJSONObject(j).getString("createSql")
                    }
            )
        }
    }

    private fun createDatabase(version: Int, tables: List<TableSpec>, seed: (SQLiteDatabase) -> Unit) {
        val file = context.getDatabasePath(databaseName)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            for (table in tables) {
                db.execSQL(table.createSql.replace("\${TABLE_NAME}", table.tableName))
                for (indexSql in table.indices) {
                    db.execSQL(indexSql.replace("\${TABLE_NAME}", table.tableName))
                }
            }
            val setupQueries = schemaJson(version).getJSONArray("setupQueries")
            for (i in 0 until setupQueries.length()) {
                db.execSQL(setupQueries.getString(i))
            }
            db.version = version
            seed(db)
        }
    }

    private fun schemaJson(version: Int): JSONObject {
        return JSONObject(schemaFile(version).readText()).getJSONObject("database")
    }

    private fun schemaFile(version: Int): File {
        val relative = "schemas/app.simple.felicity.repository.database.instances.AudioDatabase/$version.json"
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (true) {
            val direct = File(dir, relative)
            if (direct.exists()) return direct
            val nested = File(dir, "repository/$relative")
            if (nested.exists()) return nested
            dir = dir.parentFile ?: error("Schema $version not found from ${System.getProperty("user.dir")}")
        }
    }
}

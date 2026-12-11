package app.simple.felicity.database

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.simple.felicity.repository.database.instances.AudioDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the real migration chain on a device/emulator via the exported schemas.
 * Complements the host-side AudioDatabaseMigrationsTest, which only checks that
 * the registry is complete.
 *
 * Run with: ./run-smoke-tests.sh app.simple.felicity.database.AudioDatabaseMigrationTest
 */
@RunWith(AndroidJUnit4::class)
class AudioDatabaseMigrationTest {

    private val databaseName = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            AudioDatabase::class.java
    )

    @After
    fun tearDown() {
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(databaseName)
    }

    @Test
    fun migratesFromVersion11To25KeepingAudioRows() {
        helper.createDatabase(databaseName, 11).apply {
            execSQL(
                    "INSERT INTO audio (hash, track, size, bitrate, duration, date_added, " +
                    "date_modified, date_taken, album_id, sampling_rate, bit_per_sample, name, title) " +
                    "VALUES (9001, 1, 100, 320, 5000, 1, 1, 1, 1, 44100, 16, 'song.mp3', 'Keep Me')"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(databaseName, 25, true, *AudioDatabase.MIGRATIONS)
        try {
            db.query("SELECT title, title_normalized FROM audio WHERE hash = 9001").use { cursor ->
                assertTrue("the audio row must survive the whole chain", cursor.moveToFirst())
                assertEquals("Keep Me", cursor.getString(0))
                // 23 → 24 backfills the search column from the title the row already had.
                assertEquals("keep me", cursor.getString(1))
            }
        } finally {
            db.close()
        }
    }

    /**
     * The direction a user comes from when they installed an upstream build.
     *
     * 24.json carries upstream's definition of version 24: the five `*_normalized` columns
     * exist there, while this fork's page table and `playback_state.origin_page_key` do not.
     * MIGRATION_24_25 has to add this fork's half without touching upstream's, or the row
     * would either vanish or lose the data the upstream scan wrote.
     */
    @Test
    fun migratesAnUpstreamVersion24DatabaseTo25WithoutLosingRows() {
        helper.createDatabase(databaseName, 24).apply {
            execSQL(
                    "INSERT INTO audio (hash, track, size, bitrate, duration, date_added, " +
                    "date_modified, date_taken, album_id, sampling_rate, bit_per_sample, name, " +
                    "title, title_normalized) " +
                    "VALUES (9002, 1, 100, 320, 5000, 1, 1, 1, 1, 44100, 16, 'upstream.mp3', " +
                    "'Motörhead', 'motorhead')"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(databaseName, 25, true, *AudioDatabase.MIGRATIONS)
        try {
            db.query("SELECT title_normalized FROM audio WHERE hash = 9002").use { cursor ->
                assertTrue("the upstream row must survive the migration", cursor.moveToFirst())
                assertEquals("the normalised value written by the upstream build must be kept",
                        "motorhead", cursor.getString(0))
            }
            assertTrue("the page table must be created for an upstream database",
                    db.hasTable("page_playback_progress"))
            assertTrue("origin_page_key must be added to playback_state",
                    db.hasColumn("playback_state", "origin_page_key"))
        } finally {
            db.close()
        }
    }

    @Test
    fun migratesTheSavedQueueIntroductionFrom18To19() {
        helper.createDatabase(databaseName, 18).close()

        val migration = AudioDatabase.MIGRATIONS.first { it.startVersion == 18 }
        helper.runMigrationsAndValidate(databaseName, 19, true, migration).close()
    }

    private fun SupportSQLiteDatabase.hasTable(table: String): Boolean {
        query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = '$table'").use { cursor ->
            return cursor.moveToFirst()
        }
    }

    private fun SupportSQLiteDatabase.hasColumn(table: String, column: String): Boolean {
        query("PRAGMA table_info(`$table`)").use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) {
                if (cursor.getString(nameIndex) == column) {
                    return true
                }
            }
            return false
        }
    }
}

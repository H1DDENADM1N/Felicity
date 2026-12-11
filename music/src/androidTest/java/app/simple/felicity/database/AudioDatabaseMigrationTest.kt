package app.simple.felicity.database

import androidx.room.testing.MigrationTestHelper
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
            db.query("SELECT title FROM audio WHERE hash = 9001").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Keep Me", cursor.getString(0))
            }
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
}

package app.simple.felicity.repository.database

import app.simple.felicity.repository.database.instances.AudioDatabase
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Guards the migration registry, not the SQL itself — the actual chain is executed by
 * the device-side AudioDatabaseMigrationTest. This catches the cheap mistake of bumping
 * the schema version without registering the matching migration, which
 * fallbackToDestructiveMigration would otherwise hide by wiping user data.
 */
class AudioDatabaseMigrationsTest {

    @Test
    fun `migration chain starts at 11 and ends at the current version`() {
        val migrations = AudioDatabase.MIGRATIONS

        assertEquals(11, migrations.first().startVersion)
        assertEquals(23, migrations.last().endVersion)
    }

    @Test
    fun `migration chain is contiguous without gaps or duplicates`() {
        val migrations = AudioDatabase.MIGRATIONS

        migrations.forEach { assertEquals(it.startVersion + 1, it.endVersion) }
        migrations.asList().zipWithNext().forEach { (older, newer) ->
            assertEquals(older.endVersion, newer.startVersion)
        }
        assertEquals(migrations.map { it.startVersion }.distinct().size, migrations.size)
    }
}

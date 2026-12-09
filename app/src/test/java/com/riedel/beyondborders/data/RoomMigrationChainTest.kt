package com.riedel.beyondborders.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Structural guard for the Room migration chain. The host JVM has no SQLite driver
 * and no Robolectric, so this cannot execute the SQL; it reads the database source
 * and the committed schema JSONs (module dir is the CWD) and checks the chain has
 * no gap. The SQL itself is covered by the androidTest migration tests.
 */
class RoomMigrationChainTest {

    private val dbSource = File(
        "src/main/java/com/riedel/beyondborders/data/db/BeyondBordersDatabase.kt",
    ).readText()
    private val schemaDir = File("schemas/com.riedel.beyondborders.data.db.BeyondBordersDatabase")

    private val currentVersion = Regex("""version\s*=\s*(\d+)""").find(dbSource)!!.groupValues[1].toInt()

    private val migrations: List<Pair<Int, Int>> =
        Regex("""object\s*:\s*Migration\((\d+),\s*(\d+)\)""").findAll(dbSource)
            .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()

    private val registered: List<String> =
        Regex("""addMigrations\(([^)]*)\)""").find(dbSource)!!.groupValues[1]
            .split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private val schemaVersions: List<Int> =
        schemaDir.listFiles { f -> f.name.matches(Regex("""\d+\.json""")) }!!
            .map { it.name.removeSuffix(".json").toInt() }.sorted()

    private val oldestSupported = migrations.minOf { it.first }

    // Pinned on purpose: the floor is derived from the very source under test, so deleting the lowest
    // migration would otherwise just lower the floor and leave every other check green. Change this
    // constant deliberately when support for an old version is dropped.
    private val pinnedOldestSupported = 8

    @Test
    fun `the lowest migration step is the pinned floor`() {
        assertEquals(pinnedOldestSupported, oldestSupported)
    }

    @Test
    fun `the declared version equals the highest exported schema`() {
        assertEquals(schemaVersions.max(), currentVersion)
    }

    @Test
    fun `a schema file exists for every version from the oldest supported to the current one`() {
        val missing = (oldestSupported..currentVersion).filter { it !in schemaVersions }
        assertTrue("missing schema JSON for versions $missing", missing.isEmpty())
    }

    @Test
    fun `every exported schema file declares the version in its own name`() {
        for (v in schemaVersions) {
            val text = File(schemaDir, "$v.json").readText()
            val declared = Regex(""""version"\s*:\s*(\d+)""").find(text)!!.groupValues[1].toInt()
            assertEquals("schemas/$v.json", v, declared)
        }
    }

    @Test
    fun `every step from the oldest supported version to the current one has exactly one migration`() {
        for (n in oldestSupported until currentVersion) {
            val count = migrations.count { it == n to n + 1 }
            assertEquals("migrations for $n -> ${n + 1}", 1, count)
        }
    }

    @Test
    fun `no migration jumps a version or runs past the current one`() {
        for ((from, to) in migrations) {
            assertEquals("Migration($from, $to) must advance one version", from + 1, to)
            assertTrue("Migration($from, $to) is beyond version $currentVersion", to <= currentVersion)
        }
    }

    @Test
    fun `every migration object is registered with the database builder`() {
        val declared = migrations.map { (a, b) -> "MIGRATION_${a}_$b" }
        assertEquals(declared.sorted(), registered.sorted())
    }

    @Test
    fun `the database builder does not fall back to destructive migration`() {
        // Comments in the builder mention the name, so look only at code lines.
        val code = dbSource.lines().filterNot { it.trim().startsWith("//") }
            .filterNot { it.trim().startsWith("*") || it.trim().startsWith("/*") }
        assertFalse(code.any { it.contains("fallbackToDestructiveMigration") })
    }
}

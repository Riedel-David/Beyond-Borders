package com.riedel.beyondborders.data.backup

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins what the app persists against the two backup rule files, so a new store cannot silently
 * join Auto Backup. Every SharedPreferences file, Room database and filesDir subpath found in the
 * sources must be excluded in both rule files or listed in [intentionallyBackedUp]. A new store
 * fails here until someone decides which it is.
 */
class BackupScopeTest {
    private val root = File("src/main/java/com/riedel/beyondborders")
    private val sources = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.map { it.readText() }.toList()
    private val code = sources.map { src -> src.lines().filterNot { it.trim().let { l -> l.startsWith("*") || l.startsWith("//") || l.startsWith("/*") } } }

    // files/cloud/snapshot.json is the one deliberate backup: the restore row in Settings reads it.
    private val intentionallyBackedUp = setOf("file:cloud")

    private val consts = sources.flatMap { Regex("""const val (\w+)\s*=\s*"([^"]+)"""").findAll(it).map { m -> m.groupValues[1] to m.groupValues[2] }.toList() }.toMap()

    private fun found(): Set<String> {
        val out = sortedSetOf<String>()
        code.flatten().forEach { line ->
            Regex("""getSharedPreferences\((\w+)""").find(line)?.let { m ->
                val name = consts[m.groupValues[1]] ?: error("Unresolved prefs name ${m.groupValues[1]}")
                out += "sharedpref:$name.xml"
            }
            if (Regex("""(?<![A-Za-z])filesDir""").containsMatchIn(line)) {
                val sub = Regex("""filesDir,\s*"([^"]+)"""").find(line)?.groupValues?.get(1) ?: error("filesDir use without a literal subpath: ${line.trim()}")
                out += "file:$sub"
            }
        }
        // Room: one database, named by BeyondBordersDatabase.NAME (plus -wal/-shm); a second builder must be added here.
        val builders = code.flatten().count { it.contains("Room.databaseBuilder") }
        assertEquals("A new Room database needs a decision in BackupScopeTest", 1, builders)
        out += "database:${consts.getValue("NAME")}"
        // WorkManager's own database lives in databases/ and is excluded too.
        out += "database:androidx.work.workdb"
        return out
    }

    private fun excluded(rules: String): Set<String> =
        Regex("""<exclude domain="(\w+)" path="([^"]+)"""").findAll(rules).map { "${it.groupValues[1]}:${it.groupValues[2]}" }.toSet()

    private fun scopes(): Map<String, Set<String>> {
        val backup = File("src/main/res/xml/backup_rules.xml").readText()
        val ext = File("src/main/res/xml/data_extraction_rules.xml").readText()
        return mapOf(
            "backup_rules" to excluded(backup),
            "cloud-backup" to excluded(ext.substringAfter("<cloud-backup>").substringBefore("</cloud-backup>")),
            "device-transfer" to excluded(ext.substringAfter("<device-transfer>").substringBefore("</device-transfer>")),
        )
    }

    @Test
    fun `every persisted store is excluded from backup or listed as intentionally backed up`() {
        val stores = found()
        assertTrue("sources scanned", stores.isNotEmpty())
        scopes().forEach { (scope, excluded) ->
            stores.filterNot { it in intentionallyBackedUp }.forEach { store ->
                assertTrue("$store is neither excluded in $scope nor listed as intentionally backed up", store in excluded)
            }
        }
    }

    @Test
    fun `the intentionally backed up stores are not excluded anywhere`() {
        scopes().forEach { (scope, excluded) ->
            intentionallyBackedUp.forEach { assertTrue("$it is listed as backed up but excluded in $scope", it !in excluded) }
        }
    }

    @Test
    fun `the known stores were actually found`() {
        val stores = found()
        listOf("sharedpref:beyondborders.settings.xml", "sharedpref:beyondborders.device.xml", "sharedpref:widget_prefs.xml", "file:datasets", "file:cloud")
            .forEach { assertTrue("scan missed $it", it in stores) }
    }
}

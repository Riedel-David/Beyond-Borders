package com.riedel.beyondborders.data.info.update

import com.riedel.beyondborders.data.info.CountryInfoRepository
import com.riedel.beyondborders.data.visa.update.sha256Hex
import java.io.File
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChooseStoredTest {
    private val now = Instant.parse("2026-12-14T08:00:00Z")
    private val env = DatasetEnv(now, appVersionCode = 40, bundleTime = Instant.parse("2026-12-01T00:00:00Z"))
    private val spec = datasetSpec("vaccines")!!
    private val text = File("src/main/assets/vaccines.json").readText()
    private val good = StoredEntry(sha256Hex(text.toByteArray()), Instant.parse("2026-12-10T00:00:00Z"), 1, 35)

    private fun stored(entry: StoredEntry = good, body: String = text, acceptedAt: Instant? = now.minusSeconds(3600)) =
        StoredDataset(body, entry, acceptedAt)

    @Test
    fun `a verified newer recent copy wins`() = assertTrue(chooseStored(spec, stored(), env))

    @Test
    fun `nothing stored means bundled`() = assertFalse(chooseStored(spec, null, env))

    @Test
    fun `text that does not hash to the recorded sha means bundled`() =
        assertFalse(chooseStored(spec, stored(body = text.replaceFirst("{", "{ ")), env))

    @Test
    fun `a copy no newer than the build means bundled`() =
        assertFalse(chooseStored(spec, stored(good.copy(revision = env.bundleTime)), env))

    @Test
    fun `a manifest accepted more than 90 days ago means bundled and one 89 days ago does not`() {
        assertFalse(chooseStored(spec, stored(acceptedAt = now.minusSeconds(91L * 86400)), env))
        assertTrue(chooseStored(spec, stored(acceptedAt = now.minusSeconds(89L * 86400)), env))
    }

    @Test
    fun `a missing acceptance time means bundled`() = assertFalse(chooseStored(spec, stored(acceptedAt = null), env))

    @Test
    fun `a format or app version this build cannot meet means bundled`() {
        assertFalse(chooseStored(spec, stored(good.copy(format = 2)), env))
        assertFalse(chooseStored(spec, stored(good.copy(minAppVersionCode = 41)), env))
    }

    @Test
    fun `a revision far in the future means bundled`() =
        assertFalse(chooseStored(spec, stored(good.copy(revision = now.plusSeconds(10L * 86400))), env))

    private fun repo(stored: StoredDataset?, bundled: String? = null, throwing: Boolean = false) = CountryInfoRepository(
        read = { name -> if (name == "vaccines.json") bundled else null },
        readStored = { id -> if (throwing) error("boom") else stored.takeIf { id == "vaccines" } },
        env = { env },
    )

    @Test
    fun `the repository uses an eligible stored copy and falls back to bundled when it will not parse`() {
        assertNotNull(runBlocking { repo(stored(), bundled = null).current() }.vaccines)
        val bad = "{}"
        val badStored = stored(StoredEntry(sha256Hex(bad.toByteArray()), good.revision, 1, 35), body = bad)
        assertNotNull("bundled used", runBlocking { repo(badStored, bundled = text).current() }.vaccines)
        assertNull("neither usable", runBlocking { repo(badStored, bundled = null).current() }.vaccines)
    }

    @Test
    fun `an exception reading the stored copy falls back to bundled`() =
        assertNotNull(runBlocking { repo(null, bundled = text, throwing = true).current() }.vaccines)

    @Test
    fun `invalidate makes the next read pick up a newly stored copy`() {
        var current: StoredDataset? = null
        val repo = CountryInfoRepository({ null }, { id -> current.takeIf { id == "vaccines" } }, { env })
        assertNull(runBlocking { repo.current() }.vaccines)
        current = stored()
        assertNull("still cached", runBlocking { repo.current() }.vaccines)
        repo.invalidate()
        assertNull(repo.cached())
        assertNotNull(runBlocking { repo.current() }.vaccines)
    }

    @Test
    fun `the manifest parser reads only allow-listed ids and skips bad entries`() {
        val json = """{"manifestVersion":1,"generatedAt":"2026-12-13T06:00:00+00:00","datasets":{
            "vaccines":{"sha256":"${"a".repeat(64)}","bytes":10,"revision":"2026-12-10T00:00:00+00:00","format":1,"minAppVersionCode":35,"large":false},
            "entry":{"sha256":"nothex","bytes":10,"revision":"2026-12-10T00:00:00+00:00","format":1,"minAppVersionCode":35},
            "../evil":{"sha256":"${"a".repeat(64)}","bytes":10,"revision":"2026-12-10T00:00:00+00:00","format":1,"minAppVersionCode":35}}}"""
        val m = parseDatasetManifest(json, "2026-12-14")!!
        assertEquals(setOf("vaccines"), m.datasets.keys)
        assertNull(parseDatasetManifest("not json", "2026-12-14"))
    }

    @Test
    fun `datasetOrigins says downloaded for an eligible stored copy and bundled otherwise`() {
        val fromStored = runBlocking { repo(stored(), bundled = null).datasetOrigins() }
        assertTrue(fromStored.getValue("vaccines").downloaded)
        val bundledOnly = runBlocking { repo(null, bundled = text).datasetOrigins() }
        assertFalse(bundledOnly.getValue("vaccines").downloaded)
        assertEquals(runCatching { org.json.JSONObject(text).optString("asOf").take(10) }.getOrNull(), bundledOnly.getValue("vaccines").day)
    }

    @Test
    fun `datasetOrigins reports a lapsed stored copy as bundled and a thrown read too`() {
        assertFalse(runBlocking { repo(stored(acceptedAt = now.minusSeconds(91L * 86400)), bundled = text).datasetOrigins() }.getValue("vaccines").downloaded)
        assertFalse(runBlocking { repo(null, bundled = text, throwing = true).datasetOrigins() }.getValue("vaccines").downloaded)
        assertNull(runBlocking { repo(null, bundled = null).datasetOrigins() }["vaccines"])
    }
}

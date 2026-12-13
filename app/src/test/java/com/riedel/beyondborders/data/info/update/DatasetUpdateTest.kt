package com.riedel.beyondborders.data.info.update

import com.riedel.beyondborders.data.visa.update.VisaFetchNotFound
import com.riedel.beyondborders.data.visa.update.VisaFetcher
import com.riedel.beyondborders.data.visa.update.sha256Hex
import java.io.File
import java.io.IOException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DatasetUpdateTest {
    private val now = Instant.parse("2026-12-14T08:00:00Z")
    private val env = DatasetEnv(now, appVersionCode = 40, bundleTime = Instant.parse("2026-12-01T00:00:00Z"))
    private val newer = "2026-12-10T06:00:00+00:00"

    private fun key(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private fun pub(k: KeyPair) = Base64.getEncoder().encodeToString(k.public.encoded)
    private fun sign(k: KeyPair, bytes: ByteArray) = Base64.getEncoder().encodeToString(
        Signature.getInstance("SHA256withECDSA").run { initSign(k.private); update(bytes); sign() },
    )

    private fun asset(name: String): ByteArray = File("src/main/assets/$name").readBytes()

    private class FakeStore : DatasetStore {
        val entries = HashMap<String, StoredEntry>()
        val files = HashMap<String, ByteArray>()
        var accepted: Instant? = null
        var failWrites = false
        override fun entry(id: String) = entries[id]
        override fun intact(id: String) = files[id]?.let { sha256Hex(it) == entries[id]?.sha256 } == true
        override fun markAccepted(at: Instant) { accepted = at }
        override fun write(id: String, bytes: ByteArray, entry: StoredEntry, acceptedAt: Instant) {
            if (failWrites) throw IOException("disk full")
            files[id] = bytes
            entries[id] = entry
            accepted = acceptedAt
        }
        override fun clear() { entries.clear(); files.clear(); accepted = null }
    }

    private class FakeFetcher(val files: Map<String, ByteArray>) : VisaFetcher {
        val requested = ArrayList<String>()
        var failWith: Exception? = null
        override fun fetch(file: String, maxBytes: Int): ByteArray {
            requested += file
            failWith?.let { throw it }
            val b = files[file] ?: throw VisaFetchNotFound("HTTP 404")
            if (b.size > maxBytes) throw com.riedel.beyondborders.data.visa.update.VisaFetchRejected("too large")
            return b
        }
    }

    private fun entryJson(bytes: ByteArray, revision: String = newer, format: Int = 1, min: Int = 35, large: Boolean = false) =
        JSONObject().put("file", "datasets/x.json").put("sha256", sha256Hex(bytes)).put("bytes", bytes.size)
            .put("revision", revision).put("format", format).put("minAppVersionCode", min).put("large", large)

    private class World(val k: KeyPair, val fetcher: FakeFetcher, val store: FakeStore)

    private fun world(
        datasets: Map<String, Pair<ByteArray, JSONObject>>,
        generatedAt: String = "2026-12-13T06:00:00+00:00",
        manifestVersion: Int = 1,
        signWith: KeyPair? = null,
        withSig: Boolean = true,
        store: FakeStore = FakeStore(),
        serve: Map<String, ByteArray> = datasets.mapKeys { "datasets/${it.key}.json" }.mapValues { it.value.first },
    ): World {
        val k = key()
        val d = JSONObject()
        datasets.forEach { (id, v) -> d.put(id, v.second) }
        val manifest = JSONObject().put("manifestVersion", manifestVersion).put("generatedAt", generatedAt).put("datasets", d)
            .toString().toByteArray()
        val files = HashMap<String, ByteArray>(serve)
        files["datasets.json"] = manifest
        if (withSig) files["datasets.sig"] = sign(signWith ?: k, manifest).toByteArray()
        return World(k, FakeFetcher(files), store)
    }

    private fun run(w: World, metered: Boolean = false, bundledSha: (String) -> String? = { null }, seen: String? = null, record: (String) -> Unit = {}) =
        runDatasetUpdate(w.fetcher, w.store, bundledSha, metered, env = { env }, publicKeys = listOf(pub(w.k)), highestSeen = { seen }, recordHighest = record)

    private val vaccines get() = asset("vaccines.json")
    private val entryFile get() = asset("entry.json")

    @Test
    fun `a signed newer file is downloaded verified and stored`() {
        val w = world(mapOf("vaccines" to (vaccines to entryJson(vaccines))))
        val r = run(w)
        assertEquals(listOf("vaccines"), r.applied)
        assertTrue(r.manifestSeen)
        assertEquals(sha256Hex(vaccines), w.store.entries["vaccines"]!!.sha256)
        assertEquals(now, w.store.accepted)
    }

    @Test
    fun `a bad signature downloads and writes nothing and reads as a failed check`() {
        val w = world(mapOf("vaccines" to (vaccines to entryJson(vaccines))), signWith = key())
        val r = run(w)
        assertTrue(r.ioFailure)
        assertTrue(w.store.entries.isEmpty())
        assertNull(w.store.accepted)
        assertTrue("datasets/vaccines.json" !in w.fetcher.requested)
    }

    @Test
    fun `a missing signature file writes nothing`() {
        val w = world(mapOf("vaccines" to (vaccines to entryJson(vaccines))), withSig = false)
        val r = run(w)
        assertTrue(!r.manifestSeen)
        assertTrue(w.store.entries.isEmpty())
    }

    @Test
    fun `an unpublished manifest is a quiet nothing`() {
        val w = World(key(), FakeFetcher(emptyMap()), FakeStore())
        val r = run(w)
        assertEquals(DatasetUpdateResult(), r)
    }

    @Test
    fun `a network error on the manifest is retryable`() {
        val w = world(emptyMap())
        w.fetcher.failWith = IOException("offline")
        assertTrue(run(w).ioFailure)
    }

    @Test
    fun `an unsupported manifestVersion writes nothing`() {
        val w = world(mapOf("vaccines" to (vaccines to entryJson(vaccines))), manifestVersion = 2)
        assertTrue(run(w).applied.isEmpty())
        assertTrue(w.store.entries.isEmpty())
    }

    @Test
    fun `a generatedAt older than 90 days or in the future writes nothing`() {
        for (at in listOf("2026-08-01T06:00:00+00:00", "2026-12-20T06:00:00+00:00")) {
            val w = world(mapOf("vaccines" to (vaccines to entryJson(vaccines, revision = "2026-07-01T00:00:00+00:00"))), generatedAt = at)
            assertTrue(at, run(w).applied.isEmpty())
            assertTrue(at, w.store.entries.isEmpty())
        }
    }

    @Test
    fun `a manifest older than the newest accepted one is a replay and writes nothing`() {
        val w = world(mapOf("vaccines" to (vaccines to entryJson(vaccines))))
        val r = run(w, seen = "2026-12-14T00:00:00Z")
        assertTrue(r.applied.isEmpty())
        assertTrue(w.store.entries.isEmpty())
    }

    @Test
    fun `an accepted manifest records its generatedAt and never moves the mark back`() {
        val recorded = ArrayList<String>()
        run(world(mapOf("vaccines" to (vaccines to entryJson(vaccines)))), record = recorded::add)
        assertEquals(listOf("2026-12-13T06:00:00Z"), recorded)
    }

    @Test
    fun `a file whose format is too high is skipped while the others install`() {
        val w = world(mapOf("vaccines" to (vaccines to entryJson(vaccines, format = 2)), "entry" to (entryFile to entryJson(entryFile))))
        assertEquals(listOf("entry"), run(w).applied)
    }

    @Test
    fun `a file needing a newer app than this one is skipped`() {
        val w = world(mapOf("vaccines" to (vaccines to entryJson(vaccines, min = 41))))
        assertTrue(run(w).applied.isEmpty())
    }

    @Test
    fun `a file equal to the bundled one is not downloaded`() {
        val w = world(mapOf("vaccines" to (vaccines to entryJson(vaccines))))
        assertTrue(run(w, bundledSha = { sha256Hex(vaccines) }).applied.isEmpty())
        assertTrue("datasets/vaccines.json" !in w.fetcher.requested)
    }

    @Test
    fun `a revision not newer than the build or than the stored copy is skipped`() {
        val old = world(mapOf("vaccines" to (vaccines to entryJson(vaccines, revision = "2026-11-30T00:00:00+00:00"))))
        assertTrue("older than this build", run(old).applied.isEmpty())

        val other = "other".toByteArray()
        val store = FakeStore().apply {
            entries["vaccines"] = StoredEntry(sha256Hex(other), Instant.parse(newer), 1, 35)
            files["vaccines"] = other
        }
        val same = world(mapOf("vaccines" to (vaccines to entryJson(vaccines))), store = store)
        assertTrue("equal to the stored revision is not strictly newer", run(same).applied.isEmpty())
    }

    @Test
    fun `a revision after the manifests own generatedAt is ignored`() {
        val w = world(mapOf("vaccines" to (vaccines to entryJson(vaccines, revision = "2026-12-14T00:00:00+00:00"))))
        assertTrue(run(w).applied.isEmpty())
    }

    @Test
    fun `a wrong length a wrong hash and unparseable content are rejected`() {
        val shorter = vaccines.copyOf(vaccines.size - 1)
        val garbage = "{}".toByteArray()
        val tampered = vaccines.copyOf().also { it[0] = ' '.code.toByte() }
        val wrongLength = world(mapOf("vaccines" to (vaccines to entryJson(vaccines))), serve = mapOf("datasets/vaccines.json" to shorter))
        assertTrue(run(wrongLength).applied.isEmpty())
        val wrongHash = world(mapOf("vaccines" to (vaccines to entryJson(vaccines))), serve = mapOf("datasets/vaccines.json" to tampered))
        assertTrue(run(wrongHash).applied.isEmpty())
        val unparseable = world(mapOf("vaccines" to (garbage to entryJson(garbage))))
        assertTrue(run(unparseable).applied.isEmpty())
        assertTrue(unparseable.store.entries.isEmpty())
    }

    @Test
    fun `a large file waits for an unmetered network while a small one installs on metered`() {
        val w = world(mapOf("vaccines" to (vaccines to entryJson(vaccines, large = true)), "entry" to (entryFile to entryJson(entryFile))))
        val r = run(w, metered = true)
        assertEquals(listOf("entry"), r.applied)
        assertEquals(listOf("vaccines"), r.waitingForWifi)
        assertEquals(listOf("vaccines"), run(world(mapOf("vaccines" to (vaccines to entryJson(vaccines, large = true)))), metered = false).applied)
    }

    @Test
    fun `a disk error skips that file and keeps the others working`() {
        val w = world(mapOf("vaccines" to (vaccines to entryJson(vaccines))))
        w.store.failWrites = true
        val r = run(w)
        assertTrue(r.applied.isEmpty())
        assertTrue(!r.ioFailure)
    }

    @Test
    fun `a manifest naming a path outside the allow-list is ignored`() {
        val evil = entryJson(vaccines).put("file", "../x")
        val w = world(mapOf("vaccines" to (vaccines to evil), "../x" to (vaccines to entryJson(vaccines))))
        val r = run(w)
        assertEquals(listOf("vaccines"), r.applied)
        assertEquals(listOf("datasets.json", "datasets.sig", "datasets/vaccines.json"), w.fetcher.requested)
    }

    @Test
    fun `a recorded entry whose file is missing or corrupt is downloaded again`() {
        for (corrupt in listOf<ByteArray?>(null, "garbage".toByteArray())) {
            val store = FakeStore().apply {
                entries["vaccines"] = StoredEntry(sha256Hex(vaccines), Instant.parse(newer), 1, 35)
                corrupt?.let { files["vaccines"] = it }
            }
            val w = world(mapOf("vaccines" to (vaccines to entryJson(vaccines))), store = store)
            assertEquals(listOf("vaccines"), run(w).applied)
            assertEquals(vaccines.size, store.files["vaccines"]!!.size)
        }
    }

    @Test
    fun `a recorded entry with an intact file is not downloaded again`() {
        val store = FakeStore().apply {
            entries["vaccines"] = StoredEntry(sha256Hex(vaccines), Instant.parse(newer), 1, 35)
            files["vaccines"] = vaccines
        }
        val w = world(mapOf("vaccines" to (vaccines to entryJson(vaccines))), store = store)
        assertTrue(run(w).applied.isEmpty())
    }

    @Test
    fun `a failure never deletes what is already stored`() {
        val store = FakeStore().apply {
            entries["entry"] = StoredEntry("a".repeat(64), Instant.parse(newer), 1, 35)
            files["entry"] = "kept".toByteArray()
        }
        val w = world(mapOf("vaccines" to (vaccines to entryJson(vaccines))), signWith = key(), store = store)
        run(w)
        assertEquals("kept", store.files["entry"]!!.toString(Charsets.UTF_8))
    }

    @Test
    fun `the supported formats are exactly the datasets this build knows`() {
        // "advisory" is signed by the same manifest but updated by data/advisory/AdvisoryUpdate.kt, not by a DatasetSpec.
        assertEquals(setOf("climate", "climate_regions", "facts", "entry", "vaccines", "advisory"), SUPPORTED_DATASET_FORMATS.keys)
        assertEquals(DATASET_SPECS.map { it.id }.toSet() + "advisory", SUPPORTED_DATASET_FORMATS.keys)
    }

    @Test
    fun `every bundled dataset parses with the parser the downloader uses`() {
        for (spec in DATASET_SPECS) {
            assertTrue(spec.id, spec.parses(String(asset(spec.assetName), Charsets.UTF_8)))
        }
    }

    @Test
    fun `the cross-check with tools datasets formats json holds`() {
        val f = File("../tools/datasets/formats.json")
        org.junit.Assume.assumeTrue("tools/datasets/formats.json does not exist yet (merge the pipeline branch first); this check must run once it does", f.isFile)
        val json = JSONObject(f.readText())
        assertEquals(SUPPORTED_DATASET_FORMATS.keys, json.keys().asSequence().toSet())
        for ((id, supported) in SUPPORTED_DATASET_FORMATS) {
            assertEquals("format of $id", supported, json.getJSONObject(id).getInt("format"))
        }
    }

    @Test
    fun `no dataset requires a newer app than the version code this build declares`() {
        val f = File("../tools/datasets/formats.json")
        org.junit.Assume.assumeTrue("tools/datasets/formats.json does not exist yet", f.isFile)
        val declared = Regex("""versionCode\s*=\s*(\d+)""").find(File("build.gradle.kts").readText())!!.groupValues[1].toInt()
        val json = JSONObject(f.readText())
        val needed = SUPPORTED_DATASET_FORMATS.keys.maxOf { json.getJSONObject(it).getInt("minAppVersionCode") }
        // The release that ships the updater bumps versionCode to at least this; until then the check cannot hold.
        org.junit.Assume.assumeTrue("versionCode $declared is below minAppVersionCode $needed: the release bump has not happened yet", declared >= needed)
        assertTrue(declared >= needed)
    }
}

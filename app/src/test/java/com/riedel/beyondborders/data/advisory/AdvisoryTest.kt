package com.riedel.beyondborders.data.advisory

import com.riedel.beyondborders.data.visa.update.VisaFetchNotFound
import com.riedel.beyondborders.data.visa.update.VisaFetchRejected
import com.riedel.beyondborders.data.visa.update.failureForStatus
import com.riedel.beyondborders.data.visa.update.VisaFetcher
import java.io.File
import java.io.IOException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assume
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdvisoryTest {

    private val now = Instant.parse("2026-11-25T00:00:00Z")
    private val fixture = File("src/test/resources/advisory_fixture.json").readText()
    private val fixtureBytes = fixture.toByteArray()
    private val data = parseAdvisory(fixture)!!

    private fun withGenerated(at: String, countries: String = """{"FR": {"US": {"stance": 1, "label": "L", "updated": "2026-01-01", "url": "https://travel.state.gov/"}}}"""): ByteArray =
        """{"dataFormat": 1, "generatedAt": "$at", "sources": {}, "countries": $countries}""".toByteArray()

    private val keyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val pubKey = Base64.getEncoder().encodeToString(keyPair.public.encoded)

    private fun sign(k: KeyPair, bytes: ByteArray) = Base64.getEncoder().encodeToString(
        Signature.getInstance("SHA256withECDSA").run { initSign(k.private); update(bytes); sign() },
    )

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun manifestFor(b: ByteArray, generatedAt: String = "2026-11-25T00:00:00Z", format: Int = 1, min: Int = 35, file: String = "advisory.json") =
        """{"manifestVersion":1,"generatedAt":"$generatedAt","datasets":{"advisory":{"file":"$file","sha256":"${sha(b)}","bytes":${b.size},""" +
            """"revision":"$generatedAt","format":$format,"minAppVersionCode":$min,"large":true}}}"""

    private fun update(
        fetcher: VisaFetcher, store: AdvisoryStore, bundled: () -> AdvisoryData?, now: () -> Instant, minCountries: Int = MIN_ADVISORY_COUNTRIES,
    ) = runAdvisoryUpdate(fetcher, store, bundled, now, minCountries, publicKeys = listOf(pubKey), appVersionCode = 40)

    /**
     * Serves advisory.json (the body) together with a datasets.json that lists exactly those bytes and a valid
     * signature, the way the publisher does. [served] replaces the file alone (tampering or a cache that is a
     * deploy behind), [manifest] the manifest alone, [signer] the key that signs it.
     */
    private inner class FakeFetcher(var body: ByteArray? = null, var fail: Exception? = null) : VisaFetcher {
        var calls = 0
        var lastFile: String? = null
        var served: ByteArray? = null
        var manifest: String? = null
        var signer: KeyPair = keyPair
        override fun fetch(file: String, maxBytes: Int): ByteArray {
            calls++
            lastFile = file
            fail?.let { throw it }
            val m = (manifest ?: manifestFor(body!!)).toByteArray()
            return when (file) {
                "datasets.json" -> m
                "datasets.sig" -> sign(signer, m).toByteArray()
                "advisory.json" -> served ?: body!!
                else -> throw VisaFetchNotFound("HTTP 404")
            }
        }
    }

    private class FakeStore(var bytes: ByteArray? = null, var failWrite: Boolean = false) : AdvisoryStore {
        override fun read() = bytes
        override fun write(bytes: ByteArray) {
            if (failWrite) throw IOException("disk")
            this.bytes = bytes
        }
    }

    // --- parseAdvisory ---------------------------------------------------------

    @Test
    fun `a well-formed file parses with the source's own wording`() {
        assertEquals(Instant.parse("2026-11-24T07:00:00Z"), data.generatedAt)
        assertEquals("Auswärtiges Amt", data.sourceLabels["DE"])
        val fr = data.forPlace("fr")
        assertEquals("Level 2: Exercise increased caution", fr.getValue("US").label)
        assertEquals(listOf("terrorism", "civil-unrest"), fr.getValue("US").tags)
        assertEquals(emptyList<String>(), fr.getValue("UK").tags)
    }

    private fun deEntry(notes: String) = parseAdvisory(
        withGenerated(
            "2026-11-24T07:00:00Z",
            """{"GE": {"DE": {"stance": 2, "label": "L", "updated": "2026-01-01", "url": "https://travel.state.gov/"$notes}}}""",
        ).toString(Charsets.UTF_8),
    )!!.forPlace("GE").getValue("DE")

    @Test
    fun `notes are read verbatim and an entry without them has an empty list`() {
        assertEquals(listOf("Von Reisen nach X wird abgeraten."), deEntry(""", "notes": ["Von Reisen nach X wird abgeraten."]""").notes)
        assertEquals(emptyList<String>(), deEntry("").notes)
        assertEquals(emptyList<String>(), data.forPlace("fr").getValue("DE").notes)
    }

    private fun deTextOnly(extra: String) = parseAdvisory(
        withGenerated(
            "2026-11-24T07:00:00Z",
            """{"GM": {"DE": {"stance": 0, "label": "L", "updated": "2026-01-01", "url": "https://www.auswaertiges-amt.de/x"$extra}}}""",
        ).toString(Charsets.UTF_8),
    )?.forPlace("GM")?.get("DE")

    @Test
    fun `a text-only entry is read with its text and no notes`() {
        val e = deTextOnly(""", "textOnly": true, "labelKey": "de_text_only", "text": ["# Titel", "Absatz."]""")!!
        assertTrue(e.textOnly)
        assertEquals(listOf("# Titel", "Absatz."), e.text)
        assertEquals(emptyList<String>(), e.notes)
        assertEquals(0, e.stance)
    }

    @Test
    fun `a text-only entry with no text is dropped`() {
        assertNull(deTextOnly(""", "textOnly": true"""))
        assertNull(deTextOnly(""", "textOnly": true, "text": []"""))
        assertNull(deTextOnly(""", "textOnly": true, "text": [" ", 5]"""))
    }

    @Test
    fun `a textOnly that is not a JSON boolean is ignored`() {
        for (v in listOf("\"true\"", "1", "null", "[true]")) {
            val e = deTextOnly(", \"textOnly\": $v")!!
            assertEquals(false, e.textOnly)
        }
        assertEquals(false, deTextOnly(", \"textOnly\": false")!!.textOnly)
        assertEquals(false, deTextOnly("")!!.textOnly)
    }

    @Test
    fun `a text-only entry is counted apart from the rated sources and never as against`() {
        val e = deTextOnly(""", "textOnly": true, "text": ["Absatz."]""")!!
        assertEquals(Agreement(against = 0, withData = 0, textOnly = 1), agreementOf(mapOf("DE" to e)))
    }

    @Test
    fun `a label key is read when it is a non-blank string and is otherwise null`() {
        assertEquals("de_partial", deEntry(""", "labelKey": "de_partial"""").labelKey)
        assertNull(deEntry("").labelKey)
        assertNull(deEntry(""", "labelKey": "  """").labelKey)
        assertNull(deEntry(""", "labelKey": 5""").labelKey)
        assertNull(deEntry(""", "labelKey": null""").labelKey)
        assertEquals("L", deEntry(""", "labelKey": 5""").label)
    }

    @Test
    fun `non-string or blank tags are dropped rather than read as the text null`() {
        assertEquals(listOf("crime"), deEntry(""", "tags": [null, "crime", 5, " "]""").tags)
    }

    @Test
    fun `non-string or blank notes are dropped and a non-array notes field is ignored`() {
        assertEquals(listOf("a", "b"), deEntry(""", "notes": ["a", 5, null, "  ", {"x": 1}, "b"]""").notes)
        assertEquals(emptyList<String>(), deEntry(""", "notes": "Von Reisen wird abgeraten"""").notes)
        assertEquals(2, deEntry(""", "notes": null""").stance)
    }

    @Test
    fun `an entry whose stance is not a JSON integer is skipped`() {
        for (bad in listOf("\"3\"", "2.9", "null", "true")) {
            val d = parseAdvisory(
                withGenerated(
                    "2026-11-24T07:00:00Z",
                    """{"GE": {"DE": {"stance": $bad, "label": "L", "updated": "2026-01-01", "url": "https://travel.state.gov/"}}}""",
                ).toString(Charsets.UTF_8),
            )!!
            assertTrue(bad, d.forPlace("GE").isEmpty())
        }
    }

    @Test
    fun `a null source label is not read as the text null`() {
        val d = parseAdvisory(
            """{"dataFormat": 1, "generatedAt": "2026-11-24T07:00:00Z", "sources": {"US": {"label": null}, "UK": {"label": "UK FCDO"}}, "countries": {}}""",
        )!!
        assertNull(d.sourceLabels["US"])
        assertEquals("UK FCDO", d.sourceLabels["UK"])
    }

    @Test
    fun `notes are capped in count and a note over the length cap is dropped never cut`() {
        assertEquals(listOf("1", "2", "3"), deEntry(""", "notes": ["1", "2", "3", "4", "5"]""").notes)
        val atCap = "x".repeat(MAX_ADVISORY_NOTE_CHARS)
        assertEquals(listOf(atCap), deEntry(""", "notes": ["$atCap"]""").notes)
        val over = "x".repeat(MAX_ADVISORY_NOTE_CHARS + 1)
        assertEquals(listOf("kept"), deEntry(""", "notes": ["$over", "kept"]""").notes)
    }

    @Test
    fun `an entry whose url is on a host outside the allow-list is dropped`() {
        val entries = parseAdvisory(
            withGenerated(
                "2026-11-24T07:00:00Z",
                """{"FR": {"US": {"stance": 1, "label": "L", "updated": "2026-01-01", "url": "https://evil.example/x"},
                    "UK": {"stance": 1, "label": "L", "updated": "2026-01-01", "url": "https://www.gov.uk.evil.example/x"},
                    "DE": {"stance": 1, "label": "L", "updated": "2026-01-01", "url": "https://www.auswaertiges-amt.de/de/-/1"}}}""",
            ).toString(Charsets.UTF_8),
        )!!.forPlace("FR")
        assertEquals(setOf("DE"), entries.keys)
    }

    @Test
    fun `an unknown dataFormat is ignored entirely`() {
        assertNull(parseAdvisory(fixture.replace("\"dataFormat\": 1", "\"dataFormat\": 2")))
    }

    @Test
    fun `malformed json or a missing generatedAt gives null rather than a throw`() {
        assertNull(parseAdvisory("not json"))
        assertNull(parseAdvisory("""{"dataFormat": 1, "countries": {}}"""))
        assertNull(parseAdvisory(""))
    }

    @Test
    fun `a bad entry is skipped on its own and the rest of the country survives`() {
        // XX has a stance of 7, an http link and a date that is not a date: nothing usable, so no country at all.
        assertTrue("XX" !in data.countries)
        assertTrue("france" !in data.countries)
        assertEquals(setOf("FR", "SY", "GL"), data.countries.keys)
    }

    @Test
    fun `a source absent for a country stays absent and is not read as a warning level`() {
        val sy = data.forPlace("SY")
        assertEquals(setOf("US", "UK"), sy.keys)
        assertNull(sy["DE"])
    }

    @Test
    fun `a territory gets only what the data holds for its own code`() {
        // Denmark has no entry in the fixture, Greenland has one; neither borrows from the other.
        assertTrue(data.forPlace("DK").isEmpty())
        assertEquals(setOf("DE"), data.forPlace("GL").keys)
        assertTrue(data.forPlace("XA").isEmpty())
    }

    // --- agreement ---------------------------------------------------------------

    @Test
    fun `agreement counts stance 3 out of the sources that have data`() {
        assertEquals(Agreement(2, 2), agreementOf(data.forPlace("SY")))
        assertEquals(Agreement(0, 3), agreementOf(data.forPlace("FR")))
        assertEquals(Agreement(0, 1), agreementOf(data.forPlace("GL")))
    }

    @Test
    fun `agreement with no data at all is zero of zero`() {
        assertEquals(Agreement(0, 0), agreementOf(emptyMap()))
    }

    @Test
    fun `stance 2 does not count as advising against travel`() {
        val e = data.forPlace("FR").getValue("US").copy(stance = 2)
        assertEquals(Agreement(0, 1), agreementOf(mapOf("US" to e)))
    }

    // --- verify and choose ---------------------------------------------------------

    @Test
    fun `a newer valid file is accepted`() {
        assertNull(verifyAdvisory(fixtureBytes, Instant.parse("2026-11-01T00:00:00Z"), now, minCountries = 1))
        assertNull(verifyAdvisory(fixtureBytes, null, now, minCountries = 1))
    }

    @Test
    fun `a file that is not newer than the copy in use is not applied`() {
        assertEquals(AdvisoryRejection.NOT_NEWER, verifyAdvisory(fixtureBytes, data.generatedAt, now, minCountries = 1))
        assertEquals(AdvisoryRejection.NOT_NEWER, verifyAdvisory(fixtureBytes, Instant.parse("2026-12-01T00:00:00Z"), now, minCountries = 1))
    }

    @Test
    fun `a future-dated file is rejected but tomorrow is tolerated`() {
        assertEquals(AdvisoryRejection.FUTURE_DATED, verifyAdvisory(withGenerated("2026-12-30T00:00:00Z"), null, now, minCountries = 1))
        assertNull(verifyAdvisory(withGenerated("2026-11-25T12:00:00Z"), null, now, minCountries = 1))
    }

    @Test
    fun `a file with no usable country is rejected so it cannot blank the section`() {
        assertEquals(AdvisoryRejection.UNPARSEABLE, verifyAdvisory(withGenerated("2026-11-24T00:00:00Z", "{}"), null, now, minCountries = 1))
        assertEquals(AdvisoryRejection.UNPARSEABLE, verifyAdvisory("junk".toByteArray(), null, now, minCountries = 1))
    }

    @Test
    fun `the stored copy wins only when strictly newer than the bundled one`() {
        val older = parseAdvisory(String(withGenerated("2026-11-01T00:00:00Z")))!!
        val newer = parseAdvisory(String(withGenerated("2026-11-24T08:00:00Z")))!!
        assertEquals(newer, chooseAdvisory(older, newer, now))
        assertEquals(data, chooseAdvisory(data, older, now))
        assertEquals(data, chooseAdvisory(data, data.copy(), now))
    }

    @Test
    fun `chooseAdvisory falls back to whichever exists and to null for neither`() {
        assertEquals(data, chooseAdvisory(null, data, now))
        assertEquals(data, chooseAdvisory(data, null, now))
        assertNull(chooseAdvisory(null, null, now))
    }

    @Test
    fun `a future-dated stored copy loses to the bundled one`() {
        val future = parseAdvisory(String(withGenerated("2027-06-01T00:00:00Z")))!!
        assertEquals(data, chooseAdvisory(data, future, now))
    }

    // --- runAdvisoryUpdate -----------------------------------------------------------

    @Test
    fun `a newer download is written to the store`() {
        val store = FakeStore()
        val fetcher = FakeFetcher(body = fixtureBytes)
        assertEquals(AdvisoryOutcome.UPDATED, update(fetcher, store, { null }, { now }, minCountries = 1))
        assertArrayEquals(fixtureBytes, store.bytes)
        assertEquals("advisory.json", fetcher.lastFile)
    }

    @Test
    fun `an offline run leaves the stored copy alone`() {
        val store = FakeStore(bytes = fixtureBytes)
        assertEquals(AdvisoryOutcome.OFFLINE, update(FakeFetcher(fail = IOException("down")), store, { null }, { now }, minCountries = 1))
        assertArrayEquals(fixtureBytes, store.bytes)
    }

    @Test
    fun `a rejected fetch or a garbage body changes nothing and does not throw`() {
        val store = FakeStore(bytes = fixtureBytes)
        assertEquals(AdvisoryOutcome.REJECTED, update(FakeFetcher(fail = VisaFetchRejected("x")), store, { null }, { now }, minCountries = 1))
        assertEquals(AdvisoryOutcome.REJECTED, update(FakeFetcher(body = "<html>".toByteArray()), store, { null }, { now }, minCountries = 1))
        assertArrayEquals(fixtureBytes, store.bytes)
    }

    @Test
    fun `an identical download is up to date and writes nothing`() {
        val store = FakeStore()
        assertEquals(AdvisoryOutcome.UP_TO_DATE, update(FakeFetcher(body = fixtureBytes), store, { data }, { now }, minCountries = 1))
        assertNull(store.bytes)
    }

    @Test
    fun `a disk failure is a rejection and not a throw`() {
        assertEquals(AdvisoryOutcome.REJECTED, update(FakeFetcher(body = fixtureBytes), FakeStore(failWrite = true), { null }, { now }, minCountries = 1))
    }

    @Test
    fun `an advisory run never touches a visa store because it has none`() {
        // Independence is structural: runAdvisoryUpdate takes only an AdvisoryStore and a fetcher,
        // so a visa failure cannot reach it and its failures cannot reach a visa run.
        val fetcher = FakeFetcher(fail = IOException("down"))
        update(fetcher, FakeStore(), { null }, { now }, minCountries = 1)
        assertEquals(1, fetcher.calls)
    }

    // --- the signed manifest ------------------------------------------------------------------

    private fun staysUntouched(f: FakeFetcher, expected: AdvisoryOutcome) {
        val store = FakeStore(bytes = fixtureBytes)
        assertEquals(expected, update(f, store, { null }, { now }, minCountries = 1))
        assertArrayEquals(fixtureBytes, store.bytes)
    }

    @Test
    fun `a file the manifest does not vouch for is never written`() {
        val newer = withGenerated("2026-11-24T08:00:00Z")
        // The manifest lists fixtureBytes' hash but the host serves other bytes: exactly the hijack the signature is for.
        staysUntouched(FakeFetcher(body = fixtureBytes).apply { served = newer }, AdvisoryOutcome.OFFLINE)
    }

    @Test
    fun `a signature or hash failure that outlives the retries is rejected and no longer retried`() {
        for (attempt in listOf(MAX_INTEGRITY_ATTEMPTS - 1, MAX_INTEGRITY_ATTEMPTS)) {
            val bad = FakeFetcher(body = fixtureBytes).apply { served = withGenerated("2026-11-24T08:00:00Z") }
            val outcome = runAdvisoryUpdate(bad, FakeStore(), { null }, { now }, 1, listOf(pubKey), 40, attempt)
            assertEquals(if (attempt < MAX_INTEGRITY_ATTEMPTS) AdvisoryOutcome.OFFLINE else AdvisoryOutcome.REJECTED, outcome)
            assertEquals(attempt < MAX_INTEGRITY_ATTEMPTS, shouldRetryAdvisory(outcome))
        }
    }

    @Test
    fun `a manifest signed with a key the app does not trust is not believed`() {
        val other = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        staysUntouched(FakeFetcher(body = withGenerated("2026-11-24T08:00:00Z")).apply { signer = other }, AdvisoryOutcome.OFFLINE)
    }

    @Test
    fun `an unsigned or missing signature is not believed either`() {
        val f = FakeFetcher(body = withGenerated("2026-11-24T08:00:00Z"))
        val noSig = object : VisaFetcher {
            override fun fetch(file: String, maxBytes: Int) = if (file == "datasets.sig") throw VisaFetchNotFound("HTTP 404") else f.fetch(file, maxBytes)
        }
        val store = FakeStore(bytes = fixtureBytes)
        assertEquals(AdvisoryOutcome.NOT_PUBLISHED, update(noSig, store, { null }, { now }, minCountries = 1))
        assertArrayEquals(fixtureBytes, store.bytes)
    }

    @Test
    fun `a manifest that does not list the advisory means nothing is signed yet and changes nothing`() {
        val body = withGenerated("2026-11-24T08:00:00Z")
        val none = """{"manifestVersion":1,"generatedAt":"2026-11-25T00:00:00Z","datasets":{}}"""
        staysUntouched(FakeFetcher(body = body).apply { manifest = none }, AdvisoryOutcome.NOT_PUBLISHED)
    }

    @Test
    fun `a manifest outside the 90 day window or of another version is rejected`() {
        val body = withGenerated("2026-11-24T08:00:00Z")
        staysUntouched(FakeFetcher(body = body).apply { manifest = manifestFor(body, generatedAt = "2026-06-01T00:00:00Z") }, AdvisoryOutcome.REJECTED)
        staysUntouched(FakeFetcher(body = body).apply { manifest = manifestFor(body).replace("\"manifestVersion\":1", "\"manifestVersion\":2") }, AdvisoryOutcome.REJECTED)
    }

    @Test
    fun `an entry for a newer format or a newer app waits for an app update`() {
        val body = withGenerated("2026-11-24T08:00:00Z")
        staysUntouched(FakeFetcher(body = body).apply { manifest = manifestFor(body, format = 2) }, AdvisoryOutcome.NEEDS_NEWER_APP)
        staysUntouched(FakeFetcher(body = body).apply { manifest = manifestFor(body, min = 41) }, AdvisoryOutcome.NEEDS_NEWER_APP)
    }

    @Test
    fun `the manifest cannot redirect the download to another path`() {
        val body = withGenerated("2026-11-24T08:00:00Z")
        staysUntouched(FakeFetcher(body = body).apply { manifest = manifestFor(body, file = "../x.json") }, AdvisoryOutcome.NOT_PUBLISHED)
    }

    @Test
    fun `parseAdvisoryManifest reads only a well-formed advisory entry`() {
        val body = fixtureBytes
        val ok = parseAdvisoryManifest(manifestFor(body), "2026-11-25") as AdvisoryManifest.Entry
        assertEquals(sha(body), ok.sha256)
        assertEquals(body.size, ok.bytes)
        assertEquals(AdvisoryManifest.Unusable, parseAdvisoryManifest("not json", "2026-11-25"))
        assertEquals(AdvisoryManifest.NoEntry, parseAdvisoryManifest(manifestFor(body).replace(sha(body), "xyz"), "2026-11-25"))
        assertEquals(AdvisoryManifest.NoEntry, parseAdvisoryManifest(manifestFor(body).replace("\"bytes\":${body.size}", "\"bytes\":0"), "2026-11-25"))
    }

    @Test
    fun `the advisory is covered by the formats json cross-check`() {
        val f = File("../tools/datasets/formats.json")
        Assume.assumeTrue(f.isFile)
        val e = org.json.JSONObject(f.readText()).getJSONObject("advisory")
        assertEquals(SUPPORTED_ADVISORY_FORMAT, e.getInt("format"))
    }

    // --- repository fallback ---------------------------------------------------------------

    @Test
    fun `a missing bundled asset means no advisory data and no crash`() = runBlocking {
        val repo = AdvisoryRepository({ null }, FakeStore(), { now })
        assertNull(repo.current())
    }

    @Test
    fun `an unparsable bundled asset means no advisory data and a throwing loader too`() = runBlocking {
        assertNull(AdvisoryRepository({ "garbage".toByteArray() }, FakeStore(), { now }).current())
        assertNull(AdvisoryRepository({ error("boom") }, FakeStore(), { now }).current())
    }

    @Test
    fun `an unparsable stored copy falls back to the bundled asset`() = runBlocking {
        val repo = AdvisoryRepository({ fixtureBytes }, FakeStore(bytes = "garbage".toByteArray()), { now })
        assertNotNull(repo.current())
        assertEquals(data, repo.current())
    }

    @Test
    fun `invalidate makes the next load see a newly stored copy`() = runBlocking {
        val store = FakeStore()
        val repo = AdvisoryRepository({ fixtureBytes }, store, { now })
        assertEquals(data.generatedAt, repo.current()!!.generatedAt)
        val before = repo.dataVersion.value
        store.bytes = withGenerated("2026-11-24T09:00:00Z")
        repo.invalidate()
        assertEquals(Instant.parse("2026-11-24T09:00:00Z"), repo.current()!!.generatedAt)
        assertTrue(repo.dataVersion.value > before)
    }

    @Test
    fun `currentWithOrigin reports a bundled copy when nothing newer is stored`() = runBlocking {
        val repo = AdvisoryRepository({ fixtureBytes }, FakeStore(), { now })
        val inUse = repo.currentWithOrigin()
        assertEquals(data, inUse.data)
        assertFalse(inUse.downloaded)
    }

    @Test
    fun `currentWithOrigin reports a downloaded copy when the stored one is strictly newer`() = runBlocking {
        val repo = AdvisoryRepository({ fixtureBytes }, FakeStore(bytes = withGenerated("2026-11-24T09:00:00Z")), { now })
        val inUse = repo.currentWithOrigin()
        assertEquals(Instant.parse("2026-11-24T09:00:00Z"), inUse.data!!.generatedAt)
        assertTrue(inUse.downloaded)
    }

    @Test
    fun `currentWithOrigin reports bundled when the stored copy is unusable and nothing when both are missing`() = runBlocking {
        assertFalse(AdvisoryRepository({ fixtureBytes }, FakeStore(bytes = "garbage".toByteArray()), { now }).currentWithOrigin().downloaded)
        val none = AdvisoryRepository({ null }, FakeStore(), { now }).currentWithOrigin()
        assertNull(none.data)
        assertFalse(none.downloaded)
    }

    @Test
    fun `currentWithOrigin shares the cache with current and follows invalidate`() = runBlocking {
        val store = FakeStore()
        var reads = 0
        val repo = AdvisoryRepository({ fixtureBytes }, object : AdvisoryStore {
            override fun read(): ByteArray? { reads++; return store.bytes }
            override fun write(bytes: ByteArray) = store.write(bytes)
        }, { now })
        repo.current()
        assertFalse(repo.currentWithOrigin().downloaded)
        assertEquals(1, reads)
        store.bytes = withGenerated("2026-11-24T09:00:00Z")
        repo.invalidate()
        assertTrue(repo.currentWithOrigin().downloaded)
    }

    // --- plausibility ------------------------------------------------------------------

    private fun manyCountries(n: Int): String =
        (0 until n).joinToString(",", "{", "}") {
            val code = "" + ('A' + it / 26) + ('A' + it % 26)
            """"$code": {"US": {"stance": 1, "label": "L", "updated": "2026-01-01", "url": "https://travel.state.gov/"}}"""
        }

    @Test
    fun `a valid file under the 150 country floor is rejected`() {
        assertEquals(AdvisoryRejection.IMPLAUSIBLE, verifyAdvisory(withGenerated("2026-11-24T00:00:00Z", manyCountries(149)), null, now))
        assertNull(verifyAdvisory(withGenerated("2026-11-24T00:00:00Z", manyCountries(150)), null, now))
    }

    @Test
    fun `an older file that would also be implausible is reported as not newer`() {
        val stale = withGenerated("2026-11-10T00:00:00Z", manyCountries(10))
        val inUse = Instant.parse("2026-11-20T00:00:00Z")
        assertEquals(AdvisoryRejection.NOT_NEWER, verifyAdvisory(stale, inUse, now, inUseCountries = 200))
    }

    @Test
    fun `a newer implausible file is still rejected as implausible`() {
        val thin = withGenerated("2026-11-24T00:00:00Z", manyCountries(10))
        assertEquals(AdvisoryRejection.IMPLAUSIBLE, verifyAdvisory(thin, Instant.parse("2026-11-20T00:00:00Z"), now, inUseCountries = 200))
    }

    @Test
    fun `a file below 80 percent of the copy in use is rejected`() {
        val b = withGenerated("2026-11-24T00:00:00Z", manyCountries(159))
        assertEquals(AdvisoryRejection.IMPLAUSIBLE, verifyAdvisory(b, null, now, inUseCountries = 200, minCountries = 1))
        assertNull(verifyAdvisory(withGenerated("2026-11-24T00:00:00Z", manyCountries(160)), null, now, inUseCountries = 200, minCountries = 1))
    }

    @Test
    fun `a truncated download does not replace a full stored copy`() {
        val full = withGenerated("2026-11-01T00:00:00Z", manyCountries(200))
        val store = FakeStore(bytes = full)
        val short = withGenerated("2026-11-24T00:00:00Z", manyCountries(160).let { manyCountries(100) })
        assertEquals(AdvisoryOutcome.REJECTED, update(FakeFetcher(body = short), store, { null }, { now }, minCountries = 1))
        assertArrayEquals(full, store.bytes)
    }

    @Test
    fun `a null label or url is rejected rather than shown as the word null`() {
        val j = """{"FR": {"US": {"stance": 1, "label": null, "updated": "2026-01-01", "url": "https://travel.state.gov/"},
                    "UK": {"stance": 1, "label": "L", "updated": "2026-01-01", "url": null},
                    "DE": {"stance": 1, "label": "L", "updated": null, "url": "https://travel.state.gov/"}}}"""
        assertTrue(parseAdvisory(String(withGenerated("2026-11-24T00:00:00Z", j)))!!.countries.isEmpty())
    }

    @Test
    fun `a load that races invalidate does not publish the stale result`() = runBlocking {
        val store = FakeStore()
        lateinit var repo: AdvisoryRepository
        var first = true
        repo = AdvisoryRepository({
            if (first) { first = false; store.bytes = withGenerated("2026-11-24T09:00:00Z"); repo.invalidate() }
            fixtureBytes
        }, store, { now })
        // The first pass reads under generation 0, invalidate() bumps it, so the pass is discarded and redone.
        assertEquals(Instant.parse("2026-11-24T09:00:00Z"), repo.current()!!.generatedAt)
    }

    // --- notes on every source, allow-list, stricter guards -----------------------------

    private fun entry(source: String, extra: String = "", url: String = "https://travel.state.gov/x") =
        """"$source": {"stance": 1, "label": "L", "updated": "2026-01-01", "url": "$url"$extra}"""

    @Test
    fun `notes are read for all three sources and an over-long one is dropped for each`() {
        val long = "x".repeat(MAX_ADVISORY_NOTE_CHARS + 1)
        val j = """{"FR": {${entry("US", ""","notes": ["US one", "US two"]""")},
            ${entry("UK", ""","notes": ["UK one"]""", "https://www.gov.uk/x")},
            ${entry("DE", ""","notes": ["a", "b", "c", "d", "$long"]""", "https://www.auswaertiges-amt.de/x")}}}"""
        val fr = parseAdvisory(String(withGenerated("2026-11-24T00:00:00Z", j)))!!.forPlace("FR")
        assertEquals(listOf("US one", "US two"), fr.getValue("US").notes)
        assertEquals(listOf("UK one"), fr.getValue("UK").notes)
        assertEquals(listOf("a", "b", "c"), fr.getValue("DE").notes)
        val capped = parseAdvisory(String(withGenerated("2026-11-24T00:00:00Z",
            """{"FR": {${entry("US", ""","notes": ["$long"]""")}}}""")))!!.forPlace("FR").getValue("US").notes
        assertTrue(capped.isEmpty())
    }

    @Test
    fun `text is read as given and non-string members or a non-array are ignored`() {
        fun text(extra: String) = parseAdvisory(String(withGenerated("2026-11-24T00:00:00Z",
            """{"FR": {${entry("US", extra)}}}""")))!!.forPlace("FR").getValue("US").text
        assertEquals(listOf("# Head", "• item", "para"), text(""","text": ["# Head", 5, null, "  ", {"x": 1}, "• item", "para"]"""))
        assertEquals(emptyList<String>(), text(""","text": "not an array""""))
        assertEquals(emptyList<String>(), text(""))
    }

    @Test
    fun `a note over the old cap no longer hides the text`() {
        val long = "x".repeat(MAX_ADVISORY_NOTE_CHARS + 1)
        val e = parseAdvisory(String(withGenerated("2026-11-24T00:00:00Z",
            """{"FR": {${entry("US", ""","notes": ["$long"], "text": ["whole text"]""")}}}""")))!!.forPlace("FR").getValue("US")
        assertTrue(e.notes.isEmpty())
        assertEquals(listOf("whole text"), e.text)
    }

    @Test
    fun `the download cap leaves room for the full-text file`() {
        assertTrue(MAX_ADVISORY_BYTES >= 4_000_000)
    }

    @Test
    fun `a url with userinfo or a lookalike host is dropped and an upper-case allowed host is kept`() {
        fun parsed(url: String) = parseAdvisory(String(withGenerated("2026-11-24T00:00:00Z", """{"FR": {${entry("US", "", url)}}}""")))!!.forPlace("FR")
        assertTrue(parsed("https://travel.state.gov@evil.example/").isEmpty())
        assertTrue(parsed("https://travel.state.gov.evil.example/").isEmpty())
        assertTrue(parsed("http://travel.state.gov/").isEmpty())
        assertEquals(1, parsed("https://TRAVEL.STATE.GOV/x").size)
    }

    private fun sourced(count: Int, vararg sources: String): ByteArray {
        val urls = mapOf("US" to "https://travel.state.gov/x", "UK" to "https://www.gov.uk/x", "DE" to "https://www.auswaertiges-amt.de/x")
        val body = (1..count).joinToString(",") { n ->
            val code = "" + ('A' + n / 26) + ('A' + n % 26)
            """"$code": {${sources.joinToString(",") { entry(it, "", urls.getValue(it)) }}}"""
        }
        return withGenerated("2026-11-24T00:00:00Z", "{$body}")
    }

    private val threeSources = mapOf("US" to 200, "UK" to 200, "DE" to 200)

    @Test
    fun `a file in which one whole source has no entries is rejected`() {
        val noDe = sourced(200, "US", "UK")
        assertEquals(AdvisoryRejection.IMPLAUSIBLE, verifyAdvisory(noDe, null, now, 200, 1, threeSources))
        assertNull(verifyAdvisory(sourced(200, "US", "UK", "DE"), null, now, 200, 1, threeSources))
    }

    @Test
    fun `a source that keeps half of its entries passes and one below half is rejected`() {
        val half = withGenerated("2026-11-24T00:00:00Z", "{" + (1..200).joinToString(",") { n ->
            val code = "" + ('A' + n / 26) + ('A' + n % 26)
            """"$code": {${entry("US")}${if (n <= 100) "," + entry("UK", "", "https://www.gov.uk/x") else ""}}"""
        } + "}")
        val inUse = mapOf("US" to 200, "UK" to 200)
        assertNull(verifyAdvisory(half, null, now, 200, 1, inUse))
        assertEquals(AdvisoryRejection.IMPLAUSIBLE, verifyAdvisory(half, null, now, 200, 1, mapOf("US" to 200, "UK" to 201)))
    }

    @Test
    fun `a small source is not guarded so a short list can shrink`() {
        assertNull(verifyAdvisory(sourced(200, "US", "UK"), null, now, 200, 1, mapOf("US" to 200, "UK" to 200, "DE" to 99)))
    }

    @Test
    fun `a run rejects a source collapse against the stored copy and leaves it alone`() {
        val full = sourced(200, "US", "UK", "DE").toString(Charsets.UTF_8).replace("2026-11-24", "2026-11-01").toByteArray()
        val store = FakeStore(bytes = full)
        assertEquals(AdvisoryOutcome.REJECTED, update(FakeFetcher(body = sourced(200, "US", "UK")), store, { null }, { now }, minCountries = 1))
        assertArrayEquals(full, store.bytes)
    }

    // --- format bump and 404 --------------------------------------------------------------

    private fun format(n: Int) = """{"dataFormat": $n, "generatedAt": "2026-11-24T00:00:00Z", "sources": {}, "countries": {}}""".toByteArray()

    @Test
    fun `a download with a newer dataFormat is its own calm outcome and leaves the stored copy untouched`() {
        val store = FakeStore(bytes = fixtureBytes)
        assertEquals(AdvisoryRejection.NEWER_FORMAT, verifyAdvisory(format(2), null, now))
        assertEquals(AdvisoryOutcome.NEEDS_NEWER_APP, update(FakeFetcher(body = format(2)), store, { null }, { now }, minCountries = 1))
        assertArrayEquals(fixtureBytes, store.bytes)
    }

    @Test
    fun `an older or missing dataFormat and plain garbage stay a rejection`() {
        assertEquals(AdvisoryRejection.UNPARSEABLE, verifyAdvisory(format(0), null, now))
        assertEquals(AdvisoryRejection.UNPARSEABLE, verifyAdvisory("<html>".toByteArray(), null, now))
    }

    @Test
    fun `a stored copy in a newer dataFormat is ignored and the bundled asset is used`() = runBlocking {
        val repo = AdvisoryRepository({ fixtureBytes }, FakeStore(bytes = format(2)), { now })
        assertEquals(data, repo.current())
    }

    @Test
    fun `a 404 is a calm not-published outcome and not a failure`() {
        val store = FakeStore(bytes = fixtureBytes)
        assertEquals(AdvisoryOutcome.NOT_PUBLISHED, update(FakeFetcher(fail = VisaFetchNotFound("HTTP 404")), store, { null }, { now }, minCountries = 1))
        assertArrayEquals(fixtureBytes, store.bytes)
    }

    @Test
    fun `http statuses map to not found, rejected or retryable`() {
        assertTrue(failureForStatus(404) is VisaFetchNotFound)
        assertTrue(failureForStatus(403) is VisaFetchRejected && failureForStatus(403) !is VisaFetchNotFound)
        for (retry in listOf(408, 429, 500, 503)) assertTrue("$retry", failureForStatus(retry) is IOException)
    }

    @Test
    fun `the worker retries only when offline`() {
        assertTrue(shouldRetryAdvisory(AdvisoryOutcome.OFFLINE))
        for (o in AdvisoryOutcome.values().filter { it != AdvisoryOutcome.OFFLINE }) assertFalse("$o", shouldRetryAdvisory(o))
    }

    @Test
    fun `a stored copy dated exactly like the bundled one loses to it`() {
        val same = parseAdvisory(fixture)!!.copy(countries = emptyMap())
        assertEquals(data, chooseAdvisory(data, same, now))
    }

    @Test
    fun `a garbage stored file is replaced by the next newer valid download`() {
        val store = FakeStore(bytes = "garbage".toByteArray())
        assertEquals(AdvisoryOutcome.UPDATED, update(FakeFetcher(body = fixtureBytes), store, { null }, { now }, minCountries = 1))
        assertArrayEquals(fixtureBytes, store.bytes)
    }

    // --- FileAdvisoryStore ---------------------------------------------------------------------

    private fun tempDir() = kotlin.io.path.createTempDirectory("advisory").toFile()

    @Test
    fun `the file store round-trips bytes and reads null before the first write`() {
        val dir = File(tempDir(), "nested")
        try {
            val s = FileAdvisoryStore(dir)
            assertNull(s.read())
            s.write(fixtureBytes)
            assertArrayEquals(fixtureBytes, FileAdvisoryStore(dir).read())
            s.write("two".toByteArray())
            assertArrayEquals("two".toByteArray(), s.read())
            assertEquals(listOf("advisory.json"), dir.list()!!.toList())
        } finally { dir.parentFile.deleteRecursively() }
    }

    @Test
    fun `a corrupt file in the store reads as bytes that parse to nothing so the bundled copy wins`() = runBlocking {
        val dir = tempDir()
        try {
            File(dir, ADVISORY_FILE).writeText("{not json")
            assertEquals(data, AdvisoryRepository({ fixtureBytes }, FileAdvisoryStore(dir), { now }).current())
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun `a write clears temp files left by a process that died mid-write`() {
        val dir = tempDir()
        try {
            File(dir, "advisory-123.tmp").writeText("half")
            File(dir, "other.txt").writeText("keep")
            FileAdvisoryStore(dir).write(fixtureBytes)
            assertEquals(setOf("advisory.json", "other.txt"), dir.list()!!.toSet())
        } finally { dir.deleteRecursively() }
    }

    // --- bundled asset ---------------------------------------------------------------------

    @Test
    fun `the bundled advisory asset parses and keeps every country it lists`() {
        val f = File("src/main/assets/advisory.json")
        Assume.assumeTrue("asset not on this branch", f.isFile)
        val text = f.readText()
        val parsed = parseAdvisory(text)
        assertNotNull(parsed)
        assertEquals(org.json.JSONObject(text).getJSONObject("countries").length(), parsed!!.countries.size)
        assertTrue(parsed.countries.size >= MIN_ADVISORY_COUNTRIES)
        // No single entry lost either (a url on a host outside the allow-list would be dropped quietly).
        val raw = org.json.JSONObject(text).getJSONObject("countries")
        val rawEntries = raw.keys().asSequence().sumOf { raw.getJSONObject(it).length() }
        assertEquals(rawEntries, parsed.countries.values.sumOf { it.size })
    }
}

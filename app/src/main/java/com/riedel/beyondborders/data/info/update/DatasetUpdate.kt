package com.riedel.beyondborders.data.info.update

import com.riedel.beyondborders.data.runCatchingUnlessStale
import com.riedel.beyondborders.BuildConfig
import com.riedel.beyondborders.data.advisory.ADVISORY_DATASET_ID
import com.riedel.beyondborders.data.advisory.SUPPORTED_ADVISORY_FORMAT
import com.riedel.beyondborders.data.info.parseClimate
import com.riedel.beyondborders.data.info.parseEntry
import com.riedel.beyondborders.data.info.parseFacts
import com.riedel.beyondborders.data.info.parseRegions
import com.riedel.beyondborders.data.info.parseVaccineAdvice
import com.riedel.beyondborders.data.visa.update.MANIFEST_MAX_AGE_DAYS
import com.riedel.beyondborders.data.visa.update.MANIFEST_MAX_FUTURE_DAYS
import com.riedel.beyondborders.data.visa.update.MANIFEST_PUBLIC_KEYS
import com.riedel.beyondborders.data.visa.update.MAX_SIGNATURE_BYTES
import com.riedel.beyondborders.data.visa.update.SIGNATURE_FILE
import com.riedel.beyondborders.data.visa.update.VisaFetchRejected
import com.riedel.beyondborders.data.visa.update.VisaFetcher
import com.riedel.beyondborders.data.visa.update.generatedAtAcceptable
import com.riedel.beyondborders.data.visa.update.generatedAtInstant
import com.riedel.beyondborders.data.visa.update.sha256Hex
import com.riedel.beyondborders.data.visa.update.verifyManifestSignature
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.json.JSONObject

/*
 * Over-the-air updates for the five reference files (climate, climate regions, facts, entry links,
 * vaccines). Same trust model as the visa updater: a signed manifest, the same keys, the same host.
 * The bundled asset is always the baseline and the fallback; a downloaded copy is used only while it
 * verifies, parses and is strictly newer than the build.
 */

/** The second signed manifest, next to manifest.json. Its signature covers its exact bytes. */
const val DATASETS_MANIFEST_FILE = "datasets.json"
const val DATASETS_SIGNATURE_FILE = "datasets.sig"

internal const val MAX_DATASETS_MANIFEST_BYTES = 64 * 1024

/** No dataset is bigger than this, whatever a (signed) manifest claims. */
internal const val MAX_DATASET_BYTES = 1024 * 1024

internal const val SUPPORTED_DATASETS_MANIFEST_VERSION = 1

/**
 * One dataset this build knows. The id, the bundled asset name and the remote path are fixed here, never
 * read from the manifest, so a signed manifest still cannot make the app fetch or write anything else.
 * [supportedFormat] is the file format this build's parser understands.
 */
internal class DatasetSpec(
    val id: String,
    val assetName: String,
    val remoteFile: String,
    val supportedFormat: Int,
    /** The real parser: true only if the text yields a usable, non-empty result. */
    val parses: (String) -> Boolean,
)

internal val DATASET_SPECS: List<DatasetSpec> = listOf(
    DatasetSpec("climate", "climate.json", "datasets/climate.json", 1) { parseClimate(it)?.places?.isNotEmpty() == true },
    DatasetSpec("climate_regions", "climate_regions.json", "datasets/climate_regions.json", 2) { parseRegions(it)?.isNotEmpty() == true },
    DatasetSpec("facts", "facts.json", "datasets/facts.json", 1) { parseFacts(it)?.places?.isNotEmpty() == true },
    DatasetSpec("entry", "entry.json", "datasets/entry.json", 1) { parseEntry(it)?.isNotEmpty() == true },
    DatasetSpec("vaccines", "vaccines.json", "datasets/vaccines.json", 1) { parseVaccineAdvice(it)?.places?.isNotEmpty() == true },
)

internal fun datasetSpec(id: String): DatasetSpec? = DATASET_SPECS.firstOrNull { it.id == id }

/**
 * The format each dataset's parser supports; tools/datasets/formats.json must agree (see the cross-check test).
 * The manifest's sixth entry, "advisory", is not a [DatasetSpec] (the advisory has its own store, worker and
 * rules, data/advisory/AdvisoryUpdate.kt) but is listed here so the cross-check covers it too.
 */
internal val SUPPORTED_DATASET_FORMATS: Map<String, Int> =
    DATASET_SPECS.associate { it.id to it.supportedFormat } + (ADVISORY_DATASET_ID to SUPPORTED_ADVISORY_FORMAT)

/** One file as the manifest describes it. [revision] is when its content last changed. */
internal data class DatasetEntry(
    val sha256: String,
    val bytes: Int,
    val revision: Instant,
    val format: Int,
    val minAppVersionCode: Int,
    val large: Boolean,
)

internal data class DatasetManifest(val generatedAt: Instant, val datasets: Map<String, DatasetEntry>)

/** What the store remembers per downloaded file; written after the file itself. */
internal data class StoredEntry(
    val sha256: String,
    val revision: Instant,
    val format: Int,
    val minAppVersionCode: Int,
)

/** A downloaded file as the repository sees it: its text, what state.json says about it, and when a manifest was last accepted. */
internal class StoredDataset(val text: String, val entry: StoredEntry, val acceptedAt: Instant?)

/** Disk side, behind an interface so [runDatasetUpdate] runs on the host with a fake. */
internal interface DatasetStore {
    /** What is recorded for [id], or null; never throws for a missing or corrupt state. */
    fun entry(id: String): StoredEntry?

    /** Whether the file [entry] describes exists and its text hashes to the recorded sha. Never throws. */
    fun intact(id: String): Boolean = true

    /** Records that a manifest was accepted at [at]; per-file entries stay as they are. */
    fun markAccepted(at: Instant)

    /** Writes the file, then its state entry. A failure at any point leaves the previous pair usable. */
    fun write(id: String, bytes: ByteArray, entry: StoredEntry, acceptedAt: Instant)

    /** Removes everything downloaded. Only "Delete everything" calls this. */
    fun clear()
}

/** The facts of the running build that decide eligibility; injectable so tests need no BuildConfig. */
internal data class DatasetEnv(val now: Instant, val appVersionCode: Int, val bundleTime: Instant)

internal fun defaultDatasetEnv() = DatasetEnv(
    now = Instant.now(),
    appVersionCode = BuildConfig.VERSION_CODE,
    bundleTime = Instant.ofEpochMilli(BuildConfig.BUNDLE_TIME_MS),
)

// --- pure functions, unit-testable without Android ---------------------------

/**
 * Null for anything the build should ignore: malformed JSON, another manifestVersion, a `generatedAt` that is
 * missing, unparseable or outside the 90-day / 2-day window. Entries are read only for the ids in
 * [DATASET_SPECS]; the manifest's own `file` field is ignored. A malformed entry, or one whose `revision` is
 * after the manifest's own `generatedAt`, is skipped on its own.
 */
internal fun parseDatasetManifest(json: String, today: String): DatasetManifest? = try {
    val root = JSONObject(json)
    if (root.optInt("manifestVersion", -1) != SUPPORTED_DATASETS_MANIFEST_VERSION) {
        null
    } else if (!generatedAtAcceptable(root.optString("generatedAt"), today)) {
        null
    } else {
        val generatedAt = generatedAtInstant(root.optString("generatedAt"))!!
        val all = root.getJSONObject("datasets")
        val out = LinkedHashMap<String, DatasetEntry>()
        for (spec in DATASET_SPECS) {
            val o = all.optJSONObject(spec.id) ?: continue
            val sha = o.optString("sha256").lowercase()
            val bytes = o.optInt("bytes", -1)
            val revision = generatedAtInstant(o.optString("revision")) ?: continue
            if (!SHA_REGEX.matches(sha) || bytes !in 1..MAX_DATASET_BYTES || revision.isAfter(generatedAt)) continue
            val format = o.optInt("format", -1)
            val min = o.optInt("minAppVersionCode", -1)
            if (format < 1 || min < 0) continue
            out[spec.id] = DatasetEntry(sha, bytes, revision, format, min, o.optBoolean("large", false))
        }
        DatasetManifest(generatedAt, out)
    }
} catch (e: Exception) {
    null
}

internal val SHA_REGEX = Regex("[0-9a-f]{64}")

/** Why a listed file is not downloaded. Null from [skipReason] means fetch it. */
internal enum class DatasetSkip { FORMAT_TOO_NEW, APP_TOO_OLD, SAME_AS_BUNDLED, SAME_AS_STORED, NOT_NEWER }

/**
 * The version gate and the strictly-newer rule for one listed file. A revision must exceed both the stored
 * revision and the build's bundle time, so a publish that lags behind a newer bundle can never override it.
 */
internal fun skipReason(
    spec: DatasetSpec,
    entry: DatasetEntry,
    stored: StoredEntry?,
    bundledSha: String?,
    env: DatasetEnv,
): DatasetSkip? = when {
    entry.format > spec.supportedFormat -> DatasetSkip.FORMAT_TOO_NEW
    env.appVersionCode < entry.minAppVersionCode -> DatasetSkip.APP_TOO_OLD
    entry.sha256 == bundledSha -> DatasetSkip.SAME_AS_BUNDLED
    entry.sha256 == stored?.sha256 -> DatasetSkip.SAME_AS_STORED
    !entry.revision.isAfter(listOfNotNull(stored?.revision, env.bundleTime).max()) -> DatasetSkip.NOT_NEWER
    else -> null
}

/**
 * Whether a stored file may be used instead of the bundled one. Every condition is re-checked on load, not
 * trusted from download time: the text must hash to what state.json recorded, the format and app version
 * must still fit this build, the revision must still be newer than the build, not from the future, and a
 * manifest must have been accepted within the last 90 days. The caller additionally parses the text and
 * falls back to bundled if that fails.
 */
internal fun chooseStored(spec: DatasetSpec, stored: StoredDataset?, env: DatasetEnv): Boolean {
    stored ?: return false
    val e = stored.entry
    val acceptedAt = stored.acceptedAt ?: return false
    return e.format <= spec.supportedFormat &&
        env.appVersionCode >= e.minAppVersionCode &&
        e.revision.isAfter(env.bundleTime) &&
        !e.revision.isAfter(env.now.plus(Duration.ofDays(MANIFEST_MAX_FUTURE_DAYS))) &&
        Duration.between(acceptedAt, env.now) <= Duration.ofDays(MANIFEST_MAX_AGE_DAYS) &&
        sha256Hex(stored.text.toByteArray(Charsets.UTF_8)) == e.sha256
}

data class DatasetUpdateResult(
    val applied: List<String> = emptyList(),
    /** Large files left for later because the network is metered. */
    val waitingForWifi: List<String> = emptyList(),
    /** True only if a network error cut the run short; the worker maps this to a retry. */
    val ioFailure: Boolean = false,
    val manifestSeen: Boolean = false,
) {
    val changed: Boolean get() = applied.isNotEmpty()
}

/**
 * One whole run: manifest, signature, per-file checks, downloads. Never throws for network trouble and
 * never deletes anything: every failure keeps what is in use. Files are independent, so one bad file does
 * not block the others. [metered] only matters for `large` files, which wait for an unmetered network.
 */
internal fun runDatasetUpdate(
    fetcher: VisaFetcher,
    store: DatasetStore,
    bundledSha: (String) -> String?,
    metered: Boolean,
    env: () -> DatasetEnv = ::defaultDatasetEnv,
    publicKeys: List<String> = MANIFEST_PUBLIC_KEYS,
    highestSeen: () -> String? = { null },
    recordHighest: (String) -> Unit = {},
): DatasetUpdateResult {
    val start = env()
    val today = start.now.atOffset(ZoneOffset.UTC).toLocalDate().toString()
    val manifest = try {
        val raw = fetcher.fetch(DATASETS_MANIFEST_FILE, MAX_DATASETS_MANIFEST_BYTES)
        val signature = fetcher.fetch(DATASETS_SIGNATURE_FILE, MAX_SIGNATURE_BYTES).toString(Charsets.UTF_8)
        // Signature first, parse second. A mismatch reads as an I/O failure on purpose: right after a deploy a
        // device can hold the old manifest with the new signature (Pages caches each file separately), and a
        // later retry heals that.
        if (!verifyManifestSignature(raw, signature, publicKeys)) return DatasetUpdateResult(ioFailure = true)
        parseDatasetManifest(raw.toString(Charsets.UTF_8), today)
    } catch (e: IOException) {
        return DatasetUpdateResult(ioFailure = true)
    } catch (e: VisaFetchRejected) {
        null
    } ?: return DatasetUpdateResult()

    // Replay guard: older than the newest manifest ever accepted is ignored; one dated ahead of today is
    // acted on but not recorded, or it would lock out every normal manifest after it.
    val seen = highestSeen()?.let { v -> runCatching { Instant.parse(v) }.getOrNull() }
    if (seen != null && manifest.generatedAt.isBefore(seen)) return DatasetUpdateResult()
    val notAhead = !manifest.generatedAt.atOffset(ZoneOffset.UTC).toLocalDate().isAfter(LocalDate.parse(today))
    if (notAhead && (seen == null || manifest.generatedAt.isAfter(seen))) runCatching { recordHighest(manifest.generatedAt.toString()) }
    runCatchingUnlessStale { store.markAccepted(start.now) }

    val applied = ArrayList<String>()
    val waiting = ArrayList<String>()
    var ioFailure = false
    for (spec in DATASET_SPECS) {
        val entry = manifest.datasets[spec.id] ?: continue
        val current = env()
        // A recorded entry whose file is missing or corrupt counts as nothing stored, so it is fetched again.
        val stored = runCatching { store.entry(spec.id)?.takeIf { store.intact(spec.id) } }.getOrNull()
        if (skipReason(spec, entry, stored, bundledSha(spec.id), current) != null) continue
        if (entry.large && metered) {
            waiting += spec.id
            continue
        }
        try {
            val bytes = fetcher.fetch(spec.remoteFile, entry.bytes)
            if (bytes.size != entry.bytes || sha256Hex(bytes) != entry.sha256) continue
            val text = try {
                Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
            } catch (e: Exception) {
                continue
            }
            if (!runCatching { spec.parses(text) }.getOrDefault(false)) continue
            // A disk error here is ours, not the network's: skip the file, no retry.
            val kept = StoredEntry(entry.sha256, entry.revision, entry.format, entry.minAppVersionCode)
            if (runCatchingUnlessStale { store.write(spec.id, bytes, kept, current.now) }.isFailure) continue
            applied += spec.id
        } catch (e: IOException) {
            ioFailure = true
        } catch (e: VisaFetchRejected) {
            // this file only
        }
    }
    return DatasetUpdateResult(applied, waiting, ioFailure, manifestSeen = true)
}

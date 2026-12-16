package com.riedel.beyondborders.data.advisory

import android.content.Context
import android.content.res.AssetManager
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.riedel.beyondborders.BeyondBordersApp
import com.riedel.beyondborders.BuildConfig
import com.riedel.beyondborders.data.ResetGuard
import com.riedel.beyondborders.data.StaleRunException
import com.riedel.beyondborders.data.runCatchingUnlessStale
import com.riedel.beyondborders.data.info.update.DATASETS_MANIFEST_FILE
import com.riedel.beyondborders.data.info.update.DATASETS_SIGNATURE_FILE
import com.riedel.beyondborders.data.info.update.MAX_DATASETS_MANIFEST_BYTES
import com.riedel.beyondborders.data.visa.update.HttpVisaFetcher
import com.riedel.beyondborders.data.visa.update.MANIFEST_PUBLIC_KEYS
import com.riedel.beyondborders.data.visa.update.MAX_SIGNATURE_BYTES
import com.riedel.beyondborders.data.visa.update.sha256Hex
import com.riedel.beyondborders.data.visa.update.verifyManifestSignature
import com.riedel.beyondborders.data.visa.update.VisaFetchNotFound
import com.riedel.beyondborders.data.visa.update.VisaFetchRejected
import com.riedel.beyondborders.data.visa.update.VisaFetcher
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/*
 * Travel advisories ride the visa updater's host, schedule and constraints but nothing else:
 * their own file, store, worker and unique work name. They share no state with the visa
 * run, so a failure on either side cannot block, alter or mark failure of the other.
 */

/** Disk side: one file. */
interface AdvisoryStore {
    fun read(): ByteArray?
    fun write(bytes: ByteArray)

    /** Removes the downloaded copy so the bundled one is all that is left; only "Delete everything" calls it. A store with nothing to delete keeps this no-op. */
    fun clear() {}
}

/**
 * `noBackupFilesDir/advisory/advisory.json`, for the same reason as the visa files: Auto
 * Backup must not carry an old copy onto a fresh install where it could outrank a newer
 * bundled asset. Reference data, so "Delete everything" leaves it alone.
 */
class FileAdvisoryStore(private val dir: File) : AdvisoryStore {
    private val lock = Any()

    override fun read(): ByteArray? = synchronized(lock) {
        File(dir, ADVISORY_FILE).takeIf { it.isFile }?.readBytes()
    }

    override fun write(bytes: ByteArray) { synchronized(lock) {
        dir.mkdirs()
        // A process killed between create and move leaves its temp file behind; nothing else uses these names.
        dir.listFiles { f -> f.name.startsWith("advisory-") && f.name.endsWith(".tmp") }?.forEach { it.delete() }
        val tmp = File.createTempFile("advisory-", ".tmp", dir)
        try {
            tmp.writeBytes(bytes)
            Files.move(tmp.toPath(), File(dir, ADVISORY_FILE).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    } }

    override fun clear() { synchronized(lock) {
        File(dir, ADVISORY_FILE).delete()
        dir.listFiles { f -> f.name.startsWith("advisory-") && f.name.endsWith(".tmp") }?.forEach { it.delete() }
    } }

    companion object {
        fun forContext(context: Context) = FileAdvisoryStore(File(context.noBackupFilesDir, "advisory"))
    }
}

/**
 * NEEDS_NEWER_APP: the published file is in a newer format than this build reads. Calm, not a
 * failure: the bundled or stored copy keeps working. NOT_PUBLISHED: the host answered 404, so there is
 * nothing to be up to date with; also calm (the worker treats it as success), but Check now says so
 * rather than claiming the data is current.
 */
enum class AdvisoryOutcome { UPDATED, UP_TO_DATE, NOT_PUBLISHED, OFFLINE, REJECTED, NEEDS_NEWER_APP }

/** Only a network failure is worth the scheduler's backoff; everything else waits for the next period. */
internal fun shouldRetryAdvisory(outcome: AdvisoryOutcome): Boolean = outcome == AdvisoryOutcome.OFFLINE

/** Signature or hash failures are retried this many times (backoff 1 h, 2 h, 4 h: about a day) before they count as rejected. */
internal const val MAX_INTEGRITY_ATTEMPTS = 3

/**
 * One whole run: manifest, signature, file, verify, write. Never throws for network trouble, and never deletes:
 * a failed or unusable fetch leaves whatever copy is stored exactly as it was.
 *
 * The advisory is the one dataset a wrong value in which is dangerous (a calm label on a country at war), so the
 * download is accepted only if the signed datasets manifest (datasets.json + datasets.sig, the same keys and rules
 * as the visa and dataset updaters) lists these exact bytes: a file that is merely on the same host is not enough.
 * There is deliberately no unsigned fallback in this build; installed apps that predate the entry keep reading
 * the same advisory.json unsigned, which is why the publisher still serves it at the root.
 *
 * A signature that does not verify, or a file that does not match the manifest, is [AdvisoryOutcome.OFFLINE] (the
 * worker retries) on the first [MAX_INTEGRITY_ATTEMPTS] tries: right after a deploy a device can hold the old
 * manifest with the new file (Pages caches each file separately), and a later try heals that. From the
 * [attempt]th retry on it is [AdvisoryOutcome.REJECTED] instead, which is not retried until the next period: a
 * mismatch that outlives the cache (a forged or broken publication) is not "offline", and the 1-hour backoff must
 * not hammer the host for ever. [attempt] is the worker's runAttemptCount (0 for a manual check).
 */
internal fun runAdvisoryUpdate(
    fetcher: VisaFetcher,
    store: AdvisoryStore,
    bundled: () -> AdvisoryData?,
    now: () -> Instant = ::nowInstant,
    minCountries: Int = MIN_ADVISORY_COUNTRIES,
    publicKeys: List<String> = MANIFEST_PUBLIC_KEYS,
    appVersionCode: Int = BuildConfig.VERSION_CODE,
    attempt: Int = 0,
): AdvisoryOutcome {
    val integrityFailure = if (attempt >= MAX_INTEGRITY_ATTEMPTS) AdvisoryOutcome.REJECTED else AdvisoryOutcome.OFFLINE
    val t = now()
    val bytes = try {
        val manifestRaw = fetcher.fetch(DATASETS_MANIFEST_FILE, MAX_DATASETS_MANIFEST_BYTES)
        val signature = fetcher.fetch(DATASETS_SIGNATURE_FILE, MAX_SIGNATURE_BYTES).toString(Charsets.UTF_8)
        if (!verifyManifestSignature(manifestRaw, signature, publicKeys)) return integrityFailure
        val today = t.atOffset(ZoneOffset.UTC).toLocalDate().toString()
        val entry = when (val m = parseAdvisoryManifest(manifestRaw.toString(Charsets.UTF_8), today)) {
            AdvisoryManifest.Unusable -> return AdvisoryOutcome.REJECTED
            AdvisoryManifest.NoEntry -> return AdvisoryOutcome.NOT_PUBLISHED
            is AdvisoryManifest.Entry -> m
        }
        if (entry.format > SUPPORTED_ADVISORY_FORMAT || entry.minAppVersionCode > appVersionCode) {
            return AdvisoryOutcome.NEEDS_NEWER_APP
        }
        val file = fetcher.fetch(ADVISORY_FILE, MAX_ADVISORY_BYTES)
        if (file.size != entry.bytes || sha256Hex(file) != entry.sha256) return integrityFailure
        file
    } catch (e: IOException) {
        return AdvisoryOutcome.OFFLINE
    } catch (e: VisaFetchNotFound) {
        // Not published yet: not the user's problem, so calm, but not "up to date" either.
        return AdvisoryOutcome.NOT_PUBLISHED
    } catch (e: VisaFetchRejected) {
        return AdvisoryOutcome.REJECTED
    }
    val stored = runCatching { store.read()?.let { parseAdvisory(it.toString(Charsets.UTF_8)) } }.getOrNull()
    val inUse = chooseAdvisory(runCatching(bundled).getOrNull(), stored, t)
    val inUseSources = inUse?.let(::advisorySourceCounts) ?: emptyMap()
    return when (verifyAdvisory(bytes, inUse?.generatedAt, t, inUse?.countries?.size ?: 0, minCountries, inUseSources)) {
        null -> if (runCatchingUnlessStale { store.write(bytes) }.isSuccess) AdvisoryOutcome.UPDATED else AdvisoryOutcome.REJECTED
        AdvisoryRejection.NOT_NEWER -> AdvisoryOutcome.UP_TO_DATE
        AdvisoryRejection.NEWER_FORMAT -> AdvisoryOutcome.NEEDS_NEWER_APP
        else -> AdvisoryOutcome.REJECTED
    }
}

/** The advisory data in use and whether it came from a downloaded copy rather than the bundled asset. */
data class AdvisoryInUse(val data: AdvisoryData?, val downloaded: Boolean)

/**
 * Parsed advisory data, bundled asset first and a downloaded copy when it is strictly newer.
 * A missing or unparsable asset is "no advisory data" ([current] is null), never a crash.
 */
class AdvisoryRepository(
    private val bundledLoader: () -> ByteArray?,
    private val store: AdvisoryStore,
    private val now: () -> Instant = ::nowInstant,
) {
    private var cache: AdvisoryData? = null
    private var cacheDownloaded = false
    private var loaded = false
    // Bumped by invalidate(); a load that began before it must not publish its stale result.
    private var generation = 0
    private val lock = Any()

    private val _dataVersion = MutableStateFlow(0)

    /** Changes on every [invalidate]; a screen holding data reloads when it does. */
    val dataVersion: StateFlow<Int> = _dataVersion.asStateFlow()

    suspend fun current(): AdvisoryData? = currentWithOrigin().data

    /**
     * The data in use together with whether it is a downloaded copy (strictly newer than the bundled asset), read
     * in one pass and cached together, so the Data status screen cannot report a different copy than the one used.
     */
    suspend fun currentWithOrigin(): AdvisoryInUse = withContext(Dispatchers.IO) {
        var result = AdvisoryInUse(null, false)
        var done = false
        while (!done) {
            val startedAt = synchronized(lock) { if (loaded) { result = AdvisoryInUse(cache, cacheDownloaded); done = true }; generation }
            if (done) break
            val bundled = runCatching { bundledLoader()?.let { parseAdvisory(it.toString(Charsets.UTF_8)) } }.getOrNull()
            val stored = runCatching { store.read()?.let { parseAdvisory(it.toString(Charsets.UTF_8)) } }.getOrNull()
            val chosen = chooseAdvisory(bundled, stored, now())
            val downloaded = chosen != null && chosen !== bundled
            // Invalidated while reading: what was read may predate the new file, so read again.
            synchronized(lock) {
                if (generation == startedAt) {
                    cache = chosen; cacheDownloaded = downloaded; loaded = true
                    result = AdvisoryInUse(chosen, downloaded); done = true
                }
            }
        }
        result
    }

    /**
     * The data if [current] has already loaded it, else null (also null for "no data"). Never
     * touches the disk, so a screen can use it as a first value without waiting for [current].
     */
    fun cached(): AdvisoryData? = synchronized(lock) { if (loaded) cache else null }

    fun invalidate() {
        synchronized(lock) { cache = null; loaded = false; generation++ }
        _dataVersion.update { it + 1 }
    }
}

internal fun readBundledAdvisory(assets: AssetManager): ByteArray? =
    runCatching { assets.open(ADVISORY_FILE).use { it.readBytes() } }.getOrNull()

suspend fun performAdvisoryUpdate(app: BeyondBordersApp, attempt: Int = 0): AdvisoryOutcome = withContext(Dispatchers.IO) {
    val container = app.container
    val guard = container.resetGuard
    val startedAt = guard.current()
    val outcome = try { runAdvisoryUpdate(
        fetcher = HttpVisaFetcher(),
        store = GuardedAdvisoryStore(container.advisoryStore, guard, startedAt),
        bundled = { runCatching { readBundledAdvisory(app.assets)?.toString(Charsets.UTF_8)?.let(::parseAdvisory) }.getOrNull() },
        attempt = attempt,
    ) } catch (e: StaleRunException) {
        // A reset overtook this run: nothing was written, and nothing is worth retrying.
        return@withContext AdvisoryOutcome.UP_TO_DATE
    }
    if (outcome == AdvisoryOutcome.UPDATED) container.advisory.invalidate()
    outcome
}

internal class GuardedAdvisoryStore(private val inner: AdvisoryStore, private val guard: ResetGuard, private val startedAt: Int) : AdvisoryStore {
    override fun read() = inner.read()
    override fun write(bytes: ByteArray) {
        if (!guard.ifCurrent(startedAt) { inner.write(bytes) }) throw StaleRunException()
    }
    override fun clear() = inner.clear()
}

class AdvisoryUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val outcome = performAdvisoryUpdate(applicationContext as BeyondBordersApp, runAttemptCount)
        if (shouldRetryAdvisory(outcome)) Result.retry() else Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.success()
    }
}

/** Same cadence and constraint as the visa job, under its own unique name. */
interface AdvisoryScheduling {
    fun sync(enabled: Boolean)

    /** Runs a check now, in the caller's coroutine. Never throws for network trouble. */
    suspend fun checkNow(): AdvisoryOutcome

    object None : AdvisoryScheduling {
        override fun sync(enabled: Boolean) = Unit
        override suspend fun checkNow(): AdvisoryOutcome = AdvisoryOutcome.UP_TO_DATE
    }
}

class WorkManagerAdvisoryScheduling(context: Context) : AdvisoryScheduling {
    private val appContext = context.applicationContext

    override fun sync(enabled: Boolean) {
        val wm = WorkManager.getInstance(appContext)
        if (!enabled) {
            wm.cancelUniqueWork(PERIODIC_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<AdvisoryUpdateWorker>(7, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.HOURS)
            .build()
        wm.enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    override suspend fun checkNow(): AdvisoryOutcome = try {
        performAdvisoryUpdate(appContext as BeyondBordersApp)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AdvisoryOutcome.REJECTED
    }

    companion object {
        const val PERIODIC_NAME = "advisory-update-periodic"
    }
}

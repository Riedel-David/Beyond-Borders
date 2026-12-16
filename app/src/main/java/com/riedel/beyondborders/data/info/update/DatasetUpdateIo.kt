package com.riedel.beyondborders.data.info.update

import android.content.Context
import android.net.ConnectivityManager
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.riedel.beyondborders.AppContainer
import com.riedel.beyondborders.BeyondBordersApp
import com.riedel.beyondborders.data.ResetGuard
import com.riedel.beyondborders.data.StaleRunException
import com.riedel.beyondborders.data.info.CountryInfoRepository
import com.riedel.beyondborders.data.visa.update.HttpVisaFetcher
import com.riedel.beyondborders.data.visa.update.VisaCheckOutcome
import com.riedel.beyondborders.data.visa.update.VisaUpdateScheduling
import com.riedel.beyondborders.data.visa.update.sha256Hex
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Downloaded reference data under `filesDir/datasets`: `<id>-<sha256>.json` per file plus `state.json`
 * ({acceptedAt, datasets: {id: {sha256, revision, format, minAppVersionCode}}}).
 *
 * filesDir (not noBackupFilesDir) with an explicit exclusion in both backup rule files; either way a
 * restored device starts from the bundled copy plus its own download. The data file is named by its hash and
 * state.json is written last, so a crash between the two leaves the old pair valid: state still points at the
 * old, still present file. The old file is removed only after state.json names the new one. A reader never
 * trusts the pair anyway: [chooseStored] re-hashes the text.
 *
 * Unlike the visa files these ARE removed by "Delete everything" ([clear], from the settings view model and
 * nowhere else). A missing or unreadable state is simply "nothing downloaded"; no read path deletes.
 */
internal class FileDatasetStore(private val dir: File) : DatasetStore {
    // The weekly worker and Check now can overlap.
    private val lock = Any()

    private data class State(val acceptedAt: Instant?, val entries: Map<String, StoredEntry>)

    private fun readState(): State = try {
        val root = JSONObject(File(dir, STATE_FILE).readText())
        val all = root.getJSONObject("datasets")
        val out = LinkedHashMap<String, StoredEntry>()
        for (spec in DATASET_SPECS) {
            val o = all.optJSONObject(spec.id) ?: continue
            val sha = o.optString("sha256")
            val revision = runCatching { Instant.parse(o.getString("revision")) }.getOrNull() ?: continue
            if (!SHA_REGEX.matches(sha)) continue
            out[spec.id] = StoredEntry(sha, revision, o.optInt("format", Int.MAX_VALUE), o.optInt("minAppVersionCode", Int.MAX_VALUE))
        }
        State(runCatching { Instant.parse(root.getString("acceptedAt")) }.getOrNull(), out)
    } catch (e: Exception) {
        State(null, emptyMap())
    }

    private fun writeState(state: State) {
        val root = JSONObject()
        state.acceptedAt?.let { root.put("acceptedAt", it.toString()) }
        val all = JSONObject()
        state.entries.forEach { (id, e) ->
            all.put(id, JSONObject().put("sha256", e.sha256).put("revision", e.revision.toString())
                .put("format", e.format).put("minAppVersionCode", e.minAppVersionCode))
        }
        root.put("datasets", all)
        atomicWrite(File(dir, STATE_FILE), root.toString().toByteArray(Charsets.UTF_8))
    }

    private fun atomicWrite(target: File, bytes: ByteArray) {
        dir.mkdirs()
        val tmp = File.createTempFile("tmp-", ".part", dir)
        try {
            tmp.writeBytes(bytes)
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }

    private fun fileFor(id: String, sha: String) = File(dir, "$id-$sha.json")

    override fun entry(id: String): StoredEntry? = synchronized(lock) { readState().entries[id] }

    override fun intact(id: String): Boolean = runCatching {
        val d = read(id) ?: return false
        sha256Hex(d.text.toByteArray(Charsets.UTF_8)) == d.entry.sha256
    }.getOrDefault(false)

    /** The stored file with its state, or null when either is missing. Reading never repairs or deletes. */
    fun read(id: String): StoredDataset? = synchronized(lock) {
        val state = readState()
        val e = state.entries[id] ?: return null
        val f = fileFor(id, e.sha256)
        if (!f.isFile) return null
        StoredDataset(f.readText(Charsets.UTF_8), e, state.acceptedAt)
    }

    override fun markAccepted(at: Instant) { synchronized(lock) {
        val s = readState()
        writeState(s.copy(acceptedAt = at))
    } }

    override fun write(id: String, bytes: ByteArray, entry: StoredEntry, acceptedAt: Instant) { synchronized(lock) {
        val before = readState()
        atomicWrite(fileFor(id, entry.sha256), bytes)
        writeState(State(acceptedAt, before.entries + (id to entry)))
        val old = before.entries[id]?.sha256
        if (old != null && old != entry.sha256) fileFor(id, old).delete()
    } }

    override fun clear() { synchronized(lock) { dir.deleteRecursively() } }

    companion object {
        const val STATE_FILE = "state.json"

        @Volatile
        private var instance: FileDatasetStore? = null

        /** One store per process, so the lock really serialises the worker, Check now and the repository's reads. */
        fun forContext(context: Context): FileDatasetStore = instance ?: synchronized(this) {
            instance ?: FileDatasetStore(File(context.applicationContext.filesDir, "datasets")).also { instance = it }
        }
    }
}

internal fun isNetworkMetered(context: Context): Boolean =
    runCatching { (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered }
        // Unknown counts as metered: the cautious answer only delays the big files.
        .getOrDefault(true)

/** Shared by the weekly worker and Check now; refreshes the running app's parsed copies when something changed. */
internal suspend fun performDatasetUpdate(
    container: AppContainer,
    context: Context,
    // The weekly worker already runs on an unmetered network only; Check now passes false because the user asked for it.
    metered: Boolean = isNetworkMetered(context),
): DatasetUpdateResult = withContext(Dispatchers.IO) {
    val appContext = context.applicationContext
    val settings = container.settings
    val guard = container.resetGuard
    val startedAt = guard.current()
    val result = try { runDatasetUpdate(
        fetcher = HttpVisaFetcher(),
        store = GuardedDatasetStore(container.datasetStore, guard, startedAt),
        bundledSha = { id ->
            val spec = datasetSpec(id)
            spec?.let { runCatching { appContext.assets.open(it.assetName).use { s -> sha256Hex(s.readBytes()) } }.getOrNull() }
        },
        metered = metered,
        highestSeen = settings::datasetsHighestGeneratedAt,
        recordHighest = { v -> guard.ifCurrent(startedAt) { settings.setDatasetsHighestGeneratedAt(v) } },
    ) } catch (e: StaleRunException) {
        // A reset overtook this run: nothing was written, and nothing is worth retrying.
        return@withContext DatasetUpdateResult()
    }
    if (result.changed) CountryInfoRepository.shared(appContext).invalidate()
    result
}

internal class GuardedDatasetStore(private val inner: DatasetStore, private val guard: ResetGuard, private val startedAt: Int) : DatasetStore {
    override fun entry(id: String) = inner.entry(id)
    override fun intact(id: String) = inner.intact(id)
    override fun markAccepted(at: Instant) {
        if (!guard.ifCurrent(startedAt) { inner.markAccepted(at) }) throw StaleRunException()
    }
    override fun write(id: String, bytes: ByteArray, entry: StoredEntry, acceptedAt: Instant) {
        if (!guard.ifCurrent(startedAt) { inner.write(id, bytes, entry, acceptedAt) }) throw StaleRunException()
    }
    override fun clear() = inner.clear()
}

class DatasetUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val container = (applicationContext as BeyondBordersApp).container
        val result = performDatasetUpdate(container, applicationContext)
        if (result.ioFailure) Result.retry() else Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Anything unexpected leaves the app on what it had.
        Result.success()
    }
}

/** Weekly job and manual check for the datasets; driven through [WithDatasets] so the one existing switch governs it. */
internal class WorkManagerDatasetScheduling(context: Context) {
    private val appContext = context.applicationContext

    fun sync(enabled: Boolean) {
        val wm = WorkManager.getInstance(appContext)
        if (!enabled) {
            wm.cancelUniqueWork(PERIODIC_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<DatasetUpdateWorker>(7, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.HOURS)
            .build()
        wm.enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    suspend fun checkNow() {
        try {
            performDatasetUpdate((appContext as BeyondBordersApp).container, appContext, metered = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Reference data never reports; the visa result is what the button shows.
        }
    }

    companion object {
        const val PERIODIC_NAME = "dataset-update-periodic"
    }
}

/**
 * The visa scheduling plus the datasets, behind the one existing "automatic update" switch and the one
 * "Check now" button. The visa outcome is what is reported; a datasets check runs after it and can neither
 * change that outcome nor throw.
 */
internal class WithDatasets(
    private val visa: VisaUpdateScheduling,
    private val sync: (Boolean) -> Unit,
    private val check: suspend () -> Unit,
) : VisaUpdateScheduling {
    override fun sync(enabled: Boolean) {
        // Each job runs whatever the other does; the first failure is rethrown afterwards so callers still see it.
        val visaFailure = runCatching { visa.sync(enabled) }.exceptionOrNull()
        val datasetsFailure = runCatching { sync.invoke(enabled) }.exceptionOrNull()
        (visaFailure ?: datasetsFailure)?.let { throw it }
    }

    override suspend fun checkNow(): VisaCheckOutcome {
        val outcome = visa.checkNow()
        check()
        return outcome
    }
}

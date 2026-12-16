package com.riedel.beyondborders

import android.content.Context
import com.riedel.beyondborders.core.Haptics
import com.riedel.beyondborders.data.backup.BackupExport
import com.riedel.beyondborders.data.backup.CloudSnapshot
import com.riedel.beyondborders.data.backup.mayReplaceSnapshot
import com.riedel.beyondborders.data.backup.shouldStageSnapshot
import com.riedel.beyondborders.data.ResetGuard
import com.riedel.beyondborders.data.db.BeyondBordersDatabase
import com.riedel.beyondborders.data.db.DatabaseHealth
import com.riedel.beyondborders.data.db.DatabaseRecovery
import com.riedel.beyondborders.data.place.PlaceRegistry
import com.riedel.beyondborders.data.place.PlaceRepository
import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.data.visa.VisaRepository
import com.riedel.beyondborders.data.visa.update.FileVisaStore
import com.riedel.beyondborders.data.visa.update.VisaStore
import com.riedel.beyondborders.data.info.CountryInfoRepository
import com.riedel.beyondborders.data.info.update.FileDatasetStore
import com.riedel.beyondborders.data.info.update.WithDatasets
import com.riedel.beyondborders.data.info.update.WorkManagerDatasetScheduling
import com.riedel.beyondborders.data.visa.update.VisaUpdateScheduling
import com.riedel.beyondborders.data.advisory.AdvisoryRepository
import com.riedel.beyondborders.data.advisory.AdvisoryScheduling
import com.riedel.beyondborders.data.advisory.AdvisoryStore
import com.riedel.beyondborders.data.advisory.FileAdvisoryStore
import com.riedel.beyondborders.data.advisory.WorkManagerAdvisoryScheduling
import com.riedel.beyondborders.data.advisory.readBundledAdvisory
import com.riedel.beyondborders.data.visa.update.WorkManagerVisaScheduling
import com.riedel.beyondborders.data.visa.update.preferStored
import com.riedel.beyondborders.ui.passport.PassportStrengthIndex
import com.riedel.beyondborders.settings.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manual dependency wiring.
 *
 * Hilt would add an annotation processor and a build-time graph for what is
 * currently a handful of objects with no branching. Everything here is `by lazy`, so
 * nothing is constructed on the launch path unless a screen actually asks for it.
 * If the object count triples, swap this for Hilt then.
 */
class AppContainer(context: Context) {
    private val appContext: Context = context.applicationContext

    val settings: SettingsStore by lazy { SettingsStore(appContext) }

    val haptics: Haptics by lazy { Haptics(appContext) }

    // Held as the Lazy rather than only as a delegated property so [checkpointDatabase]
    // can ask whether it was ever opened without opening it.
    private val databaseLazy = lazy { BeyondBordersDatabase.open(appContext) }

    private val database: BeyondBordersDatabase get() = databaseLazy.value

    private val _databaseHealth = MutableStateFlow<DatabaseHealth>(DatabaseHealth.Unknown)

    /**
     * Whether [database] can be opened at all, so the UI can offer a way out instead
     * of crashing on its first query. See [DatabaseRecovery].
     */
    val databaseHealth: StateFlow<DatabaseHealth> = _databaseHealth.asStateFlow()

    /**
     * Run the probe. Called once from `Application.onCreate`, and again after a wipe.
     *
     * Blocking, like [DatabaseRecovery.probe] itself — the callers put it on IO.
     */
    fun refreshDatabaseHealth() {
        _databaseHealth.value = DatabaseRecovery.probe(appContext)
    }

    /**
     * Fold the write-ahead log back into `beyondborders.db`.
     *
     * The database is excluded from Auto Backup now (see `backup_rules.xml`), so this
     * is no longer about backup consistency — it is crash recovery: folding `-wal` back
     * in as the app leaves the foreground shrinks how much a hard kill or a wiped app
     * process could lose to whatever was still sitting unflushed.
     *
     * Blocking — the caller puts it on IO. Silent on failure: this runs on the way out
     * of the app, and the WAL staying put for another round is not worth a crash.
     */
    fun checkpointDatabase() {
        // Not worth opening the file for, and on the recovery path it cannot be opened
        // at all — the probe having failed is exactly why nothing has touched it.
        if (!databaseLazy.isInitialized()) return
        runCatching {
            databaseLazy.value.openHelper.writableDatabase
                .query("PRAGMA wal_checkpoint(TRUNCATE)")
                // rawQuery is lazy: the pragma only runs once the cursor is filled.
                .use { it.moveToFirst() }
        }
    }

    val places: PlaceRepository by lazy {
        PlaceRepository(
            registryLoader = { PlaceRegistry.load(appContext.assets) },
            database = database,
            deviceId = settings.deviceId,
        )
    }

    /** Downloaded visa files; see [FileVisaStore] for why they sit in noBackupFilesDir. "Delete everything" removes them. */
    val visaStore: VisaStore by lazy { FileVisaStore.forContext(appContext) }

    /**
     * Downloaded reference data (climate, facts, entry links, vaccines); see [FileDatasetStore].
     * "Delete everything" removes these, like the visa files.
     */
    internal val datasetStore: FileDatasetStore by lazy { FileDatasetStore.forContext(appContext) }

    private val datasetScheduling by lazy { WorkManagerDatasetScheduling(appContext) }

    /** The visa scheduling plus the datasets: one switch, one Check now button, two jobs. */
    val visaUpdates: VisaUpdateScheduling by lazy {
        WithDatasets(WorkManagerVisaScheduling(appContext), datasetScheduling::sync, datasetScheduling::checkNow)
    }

    /**
     * What "Delete everything" calls, and nothing else does: the downloaded dataset and visa files (the visa
     * names reveal which passports were requested) and the parsed copies. The
     * accepted-manifest mark is a settings key outside KEPT_KEYS, so resetAll() has already cleared it. No read
     * path calls this: an empty or unreadable store is also what a fresh install looks like.
     */
    fun clearDownloadedDatasets() {
        // A run that began after [beginReset] but before this wipe must not write into the emptied stores either.
        resetGuard.bump()
        datasetStore.clear()
        visaStore.clear()
        visa.invalidate()
        CountryInfoRepository.shared(appContext).invalidate()
        advisoryStore.clear()
        advisory.invalidate()
        // The periodic jobs were cancelled by [beginReset]; the on/off switch survives the reset, so honour it again.
        runCatching { visaUpdates.sync(settings.visaAutoUpdate.value) }
        runCatching { advisoryUpdates.sync(settings.visaAutoUpdate.value) }
    }

    /** Stale-run guard for the three updaters; bumped only by [beginReset], never by a read that finds nothing. */
    val resetGuard = ResetGuard()

    /**
     * First step of "Delete everything", before anything is wiped: a run that started earlier can no longer
     * write (the generation moves on), and the weekly jobs are cancelled so none starts mid-wipe.
     * [clearDownloadedDatasets] re-enqueues them at the end.
     */
    fun beginReset() {
        resetGuard.bump()
        val wm = androidx.work.WorkManager.getInstance(appContext)
        UPDATE_WORK_NAMES.forEach { wm.cancelUniqueWork(it) }
    }

    /** Downloaded travel advisories; independent of the visa files, see AdvisoryUpdate.kt. */
    val advisoryStore: AdvisoryStore by lazy { FileAdvisoryStore.forContext(appContext) }

    val advisoryUpdates: AdvisoryScheduling by lazy { WorkManagerAdvisoryScheduling(appContext) }

    val advisory: AdvisoryRepository by lazy {
        AdvisoryRepository(bundledLoader = { readBundledAdvisory(appContext.assets) }, store = advisoryStore)
    }

    val visa: VisaRepository by lazy {
        VisaRepository(registryLoader = ::loadVisa, passportsLoader = { VisaRegistry.availablePassports(appContext.assets) })
    }

    // The bundled asset is the baseline and the fallback; a downloaded copy
    // only wins when it parses and is strictly newer.
    private fun loadVisa(passport: String): VisaRegistry =
        preferStored(VisaRegistry.load(appContext.assets, passport)) {
            visaStore.read(passport)?.let { VisaRegistry.parse(it.toString(Charsets.UTF_8), "$passport (downloaded)") }
        }

    /** Streams all bundled passports to rank the primary one; never holds them (see its doc). */
    val passportStrength: PassportStrengthIndex by lazy {
        PassportStrengthIndex(::loadVisa) { VisaRegistry.availablePassports(appContext.assets) }
    }

    val cloudSnapshot: CloudSnapshot by lazy { CloudSnapshot(appContext) }

    /**
     * Refresh the snapshot Auto Backup carries.
     *
     * An empty export does nothing at all — not write, not delete. The empty case is
     * exactly the state a fresh install sits in right after a restore: the database
     * is empty because nothing has been imported yet, but the snapshot next to it is
     * the whole reason a Restore row has anything to offer. Deleting it here on the
     * very first `onPause` would erase it before it was ever read.
     * [SettingsViewModel.deleteEverything] deletes the snapshot explicitly instead —
     * that is the one place "no history" is a real action rather than "not yet".
     */
    suspend fun stageCloudSnapshot() {
        // The recovery screen is showing: touching `places` would open the very
        // database that failed the probe, and throw. Unknown means not probed yet.
        if (_databaseHealth.value != DatabaseHealth.Usable) return
        runCatching {
            val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
            // The export is only built up front for the one-time adoption check; after
            // that a pause that may not write costs a file check, not a full export.
            var export: BackupExport? = null
            if (cloudSnapshot.adoptionPending()) {
                val built = places.exportBackup()
                export = built
                cloudSnapshot.adoptLegacySnapshot(
                    updatedInPlace = info.lastUpdateTime > info.firstInstallTime,
                    localHasHistory = shouldStageSnapshot(built),
                )
            }
            // A restored snapshot nobody has imported yet is the only copy of the
            // history; see [mayReplaceSnapshot].
            if (!mayReplaceSnapshot(cloudSnapshot.exists(), cloudSnapshot.isOwned())) return
            val toStage = export ?: places.exportBackup()
            if (shouldStageSnapshot(toStage)) cloudSnapshot.write(toStage.json)
        }
    }
}

/** The unique periodic work of the three updaters, cancelled by [AppContainer.beginReset]; referenced, not retyped, so a rename cannot make the cancel a no-op. */
internal val UPDATE_WORK_NAMES = listOf(
    WorkManagerVisaScheduling.PERIODIC_NAME,
    WorkManagerDatasetScheduling.PERIODIC_NAME,
    WorkManagerAdvisoryScheduling.PERIODIC_NAME,
)

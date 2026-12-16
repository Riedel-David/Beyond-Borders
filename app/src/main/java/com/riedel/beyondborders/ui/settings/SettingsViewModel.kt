package com.riedel.beyondborders.ui.settings

import android.util.Log
import android.content.ContentResolver
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.backup.BackupFormatException
import com.riedel.beyondborders.data.backup.BackupMerge
import com.riedel.beyondborders.data.backup.CloudSnapshot
import com.riedel.beyondborders.data.visa.update.VisaCheckOutcome
import com.riedel.beyondborders.data.visa.update.VisaUpdateScheduling
import com.riedel.beyondborders.data.advisory.AdvisoryOutcome
import com.riedel.beyondborders.data.advisory.AdvisoryRepository
import com.riedel.beyondborders.data.advisory.AdvisoryScheduling
import com.riedel.beyondborders.data.backup.TravelBackup
import com.riedel.beyondborders.data.place.PlaceRepository
import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.settings.Denominator
import com.riedel.beyondborders.settings.MapBase
import com.riedel.beyondborders.settings.MapColors
import com.riedel.beyondborders.settings.MapHue
import com.riedel.beyondborders.settings.MapSlot
import com.riedel.beyondborders.settings.PassportSlot
import com.riedel.beyondborders.settings.SettingsStore
import com.riedel.beyondborders.settings.ThemeMode
import com.riedel.beyondborders.settings.UnitPreference
import com.riedel.beyondborders.settings.UnitSystem
import com.riedel.beyondborders.settings.VaccineId
import com.riedel.beyondborders.ui.Freshness
import com.riedel.beyondborders.ui.UiText
import com.riedel.beyondborders.ui.advisoryFreshness
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import com.riedel.beyondborders.data.info.PassportValidity
import java.time.ZoneOffset
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the file-transfer row under the export and import buttons is showing. */
sealed interface TransferState {
    data object Idle : TransferState
    data object Busy : TransferState
    data class Done(val message: UiText) : TransferState
    data class Failed(val message: UiText) : TransferState
}

/** What the Check now row shows: nothing, a spinner, or what the last check came to. */
sealed interface VisaCheckState {
    data object Idle : VisaCheckState
    data object Running : VisaCheckState
    data class Done(val outcome: VisaCheckOutcome, val advisory: AdvisoryOutcome) : VisaCheckState
}

/**
 * The confirmation dialog between picking a file and actually importing it.
 *
 * [sampleCodes] are capped here but resolved to names in the screen, from the same
 * localized places as the rest of the UI: [plan] only carries codes, and "DE" means
 * nothing to a user deciding whether to trust a file.
 */
data class ImportPreview(val plan: BackupMerge.Plan, val sampleCodes: List<String>)

/**
 * Preferences, plus getting the travel history in and out of the app.
 *
 * The two live together because they are the same kind of thing from the user's
 * side: rarely touched, and about the app rather than about a place.
 *
 * File contents are read and written here rather than in the composable so the work
 * stays off the main thread and survives a rotation. Everything interesting about
 * the *format* lives in [TravelBackup] and [BackupMerge]; this class only moves
 * bytes and turns the result into a sentence.
 */
class SettingsViewModel(
    private val settings: SettingsStore,
    private val places: PlaceRepository,
    private val resolver: ContentResolver,
    private val snapshot: CloudSnapshot,
    private val visaUpdates: VisaUpdateScheduling = VisaUpdateScheduling.None,
    private val today: () -> LocalDate = LocalDate::now,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val advisoryUpdates: AdvisoryScheduling = AdvisoryScheduling.None,
    private val advisory: AdvisoryRepository? = null,
    private val clearDatasets: () -> Unit = {},
    private val beginReset: () -> Unit = {},
) : ViewModel() {

    val themeMode: StateFlow<ThemeMode> = settings.themeMode
    val mapColors: StateFlow<MapColors> = settings.mapColors
    val mapBase: StateFlow<MapBase> = settings.mapBase
    val denominator: StateFlow<Denominator> = settings.denominator
    val hapticsEnabled: StateFlow<Boolean> = settings.hapticsEnabled
    val pureBlack: StateFlow<Boolean> = settings.pureBlack
    // Null for as long as no passport is chosen, which is a steady state since the
    // welcome screen can be skipped: shown as "Not set" rather than as the fallback
    // passport, which would claim a choice the user never made.
    val nationality: StateFlow<String?> = settings.nationality
    val secondNationality: StateFlow<String?> = settings.secondNationality
    val partnerNationality: StateFlow<String?> = settings.partnerNationality
    val primaryExpiry: StateFlow<LocalDate?> = settings.passportExpiry(PassportSlot.PRIMARY)
    val secondExpiry: StateFlow<LocalDate?> = settings.passportExpiry(PassportSlot.SECOND)
    val lastBackupAt: StateFlow<Long?> = settings.lastBackupAt
    val visaAutoUpdate: StateFlow<Boolean> = settings.visaAutoUpdate
    val vaccines: StateFlow<Set<VaccineId>> = settings.vaccines
    val unitPreference: StateFlow<UnitPreference> = settings.unitPreference
    val unitSystem: StateFlow<UnitSystem> = settings.unitSystem

    // Epoch millis of the advisory data in use (bundled or downloaded), null when there is none.
    // Reloaded whenever a download replaces it, so a finished Check now shows the new date.
    private val _advisoryAsOf = MutableStateFlow<Long?>(null)
    val advisoryAsOf: StateFlow<Long?> = _advisoryAsOf.asStateFlow()

    init {
        advisory?.let { repo ->
            viewModelScope.launch {
                repo.dataVersion.collect { _advisoryAsOf.value = repo.current()?.generatedAt?.toEpochMilli() }
            }
        }
    }

    // The detail of an unexpected failure goes to the log; the user sees the generic text.
    private fun loggedFailure(t: Throwable, @StringRes fallback: Int): UiText {
        if (t !is TransferException && t !is BackupFormatException) Log.w("Transfer", "backup operation failed", t)
        return failureText(t, fallback)
    }

    private val _transfer = MutableStateFlow<TransferState>(TransferState.Idle)
    val transfer: StateFlow<TransferState> = _transfer.asStateFlow()

    // Holds the picked file's text between the preview and the user's confirmation
    // so confirming applies exactly what was previewed rather than re-reading the
    // URI — the user could have swapped the file in the meantime. Bounded by
    // MAX_IMPORT_BYTES, so holding it is cheap. Cleared whenever the flow ends,
    // confirmed or not.
    private var pendingImportText: String? = null

    private val _importPreview = MutableStateFlow<ImportPreview?>(null)
    val importPreview: StateFlow<ImportPreview?> = _importPreview.asStateFlow()

    // Separate from [transfer] even though it is the same shape: the two live under
    // different sections, and sharing one flow would surface a delete's result (or an
    // export's) under the wrong heading.
    private val _reset = MutableStateFlow<TransferState>(TransferState.Idle)
    val reset: StateFlow<TransferState> = _reset.asStateFlow()

    // Whether the snapshot file is on disk. Seeded off the main thread rather than
    // read in the constructor — `snapshot.exists()` is a stat call, and this class
    // is constructed during composition. Otherwise only ever written from inside
    // this class: after a restore lands, a delete, or a snapshot found to have
    // vanished underneath a tap.
    private val _snapshotFilePresent = MutableStateFlow(false)

    // Whether this install owns the snapshot file (see [CloudSnapshot.isOwned]). Mirrors
    // the marker; refreshed here whenever this class changes it (restore, delete).
    private val _snapshotOwned = MutableStateFlow(false)

    // True only while the pending import is the cloud snapshot itself, so that only a
    // Restore-row import claims the snapshot and a generic file import cannot release it.
    private var pendingIsSnapshot = false

    init {
        viewModelScope.launch {
            val (present, owned) = withContext(Dispatchers.IO) { snapshot.exists() to snapshot.isOwned() }
            _snapshotFilePresent.value = present
            _snapshotOwned.value = owned
        }
    }

    /**
     * Whether the Restore row belongs on screen: the file is there and either the
     * local history is empty or the file is still unowned (see
     * [shouldOfferSnapshotRestore]). An unowned snapshot stays offered even over
     * existing history because staging is frozen until it is claimed, and importing
     * is a merge, so restoring onto non-empty history cannot lose anything.
     */
    val snapshotAvailable: StateFlow<Boolean> =
        combine(_snapshotFilePresent, _snapshotOwned, places.statuses) { present, owned, statuses ->
            shouldOfferSnapshotRestore(present, owned, historyEmpty = statuses.isEmpty())
        }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), false)

    fun setThemeMode(mode: ThemeMode) = settings.setThemeMode(mode)

    fun setUnitPreference(value: UnitPreference) = settings.setUnitPreference(value)
    fun setVaccine(id: VaccineId, held: Boolean) = settings.setVaccine(id, held)

    fun setMapHue(slot: MapSlot, hue: MapHue) = settings.setMapHue(slot, hue)

    fun resetMapColors() = settings.resetMapColors()

    fun setMapBase(base: MapBase) = settings.setMapBase(base)

    fun setDenominator(value: Denominator) = settings.setDenominator(value)

    fun setHapticsEnabled(enabled: Boolean) = settings.setHapticsEnabled(enabled)

    fun setVisaAutoUpdate(enabled: Boolean) {
        settings.setVisaAutoUpdate(enabled)
        // Guarded like BeyondBordersApp: a failure scheduling one job must not skip the other or
        // reach the UI thread. Neither sync is a suspend function, so this cannot swallow a cancellation.
        runCatching { visaUpdates.sync(enabled) }
        // The one switch covers both weekly jobs; they stay separate jobs.
        runCatching { advisoryUpdates.sync(enabled) }
        // A stale "Up to date" beside a switch that was just flipped reads as a reply to it.
        clearVisaResult()
    }

    /** Drops a finished result; a check still running is left alone. */
    fun clearVisaResult() {
        if (_visaCheck.value is VisaCheckState.Done) _visaCheck.value = VisaCheckState.Idle
    }

    private val _visaCheck = MutableStateFlow<VisaCheckState>(VisaCheckState.Idle)
    val visaCheck: StateFlow<VisaCheckState> = _visaCheck.asStateFlow()

    /** Independent of the automatic-update switch. A tap while one is running is ignored. */
    fun checkVisaNow() {
        // viewModelScope is on the main thread, so this read-then-write cannot interleave.
        if (_visaCheck.value == VisaCheckState.Running) return
        _visaCheck.value = VisaCheckState.Running
        viewModelScope.launch {
            _visaCheck.value = withContext(Dispatchers.IO) {
                checkBoth(visa = visaUpdates::checkNow, advisory = advisoryUpdates::checkNow)
            }
        }
    }

    fun setPureBlack(enabled: Boolean) = settings.setPureBlack(enabled)

    fun setNationality(value: String) = settings.setNationality(value)

    fun setSecondNationality(value: String?) = settings.setSecondNationality(value)

    fun setPartnerNationality(value: String?) = settings.setPartnerNationality(value)

    fun setPassportExpiry(slot: PassportSlot, date: LocalDate?) = settings.setPassportExpiry(slot, date)

    fun todayDate(): LocalDate = today()

    /** What the save dialog opens with. The user can rename it. */
    fun suggestedFileName(): String = TravelBackup.suggestedFileName(today().toString())

    fun dismissTransfer() {
        _transfer.value = TransferState.Idle
    }

    fun dismissReset() {
        _reset.value = TransferState.Idle
    }

    /**
     * The emergency reset. The screen is responsible for confirming first — this
     * assumes that already happened and just does it.
     *
     * No [TransferState.Done] on success: [SettingsStore.resetAll] sends
     * the user straight to the welcome screen, which is confirmation enough. A
     * "deleted" dialog on top of that would need its own dismissal before the
     * welcome screen underneath became visible.
     */
    fun deleteEverything() {
        if (_reset.value == TransferState.Busy) return
        _reset.value = TransferState.Busy
        viewModelScope.launch {
            _reset.value = try {
                // Off the main thread: bumping the generation waits for any in-flight guarded disk write.
                withContext(Dispatchers.IO) { runCatching { beginReset() } }
                places.deleteAll()
                settings.resetAll()
                withContext(Dispatchers.IO) {
                    snapshot.delete()
                    // The downloaded reference data goes too; the bundled copy is what is left.
                    clearDatasets()
                    // Only enqueues the upload — it does not run synchronously and does
                    // not confirm anything reached Google, but it is what turns the
                    // emptied state into what Auto Backup carries next, overwriting
                    // whatever pre-existing cloud copy this device had.
                    snapshot.notifyBackupChanged()
                }
                _snapshotFilePresent.value = false
                _snapshotOwned.value = false
                TransferState.Idle
            } catch (e: Exception) {
                // [beginReset] cancelled the weekly jobs; a failed wipe must not leave them off until the next launch.
                runCatching { visaUpdates.sync(settings.visaAutoUpdate.value) }
                runCatching { advisoryUpdates.sync(settings.visaAutoUpdate.value) }
                TransferState.Failed(loggedFailure(e, R.string.backup_delete_failed))
            }
        }
    }

    /** Write the whole history to a location the user picked in the file picker. */
    fun export(uri: Uri) {
        if (_transfer.value == TransferState.Busy) return
        _transfer.value = TransferState.Busy
        viewModelScope.launch {
            _transfer.value = try {
                val export = places.exportBackup()
                withContext(Dispatchers.IO) {
                    // "wt" truncates. Without the t, overwriting a longer previous
                    // backup leaves its tail behind and produces a file that is
                    // valid JSON followed by garbage.
                    val stream = resolver.openOutputStream(uri, "wt")
                        ?: throw TransferException(UiText.Res(R.string.backup_write_open_failed))
                    stream.use { it.write(export.json.toByteArray()) }
                }
                // Only here, after the write returned: a failed or cancelled export
                // reaches the catch below and leaves the last good date alone.
                if (isWorthStamping(export.places, export.removals)) settings.setLastBackupAt(nowMillis())
                TransferState.Done(exportMessage(export.places, export.removals))
            } catch (e: Exception) {
                // Deliberately broad: this is a user-chosen file on a provider we
                // know nothing about, and every plausible failure — permission
                // revoked, SD card pulled, provider crash — should be a sentence on
                // screen rather than a crash on a screen full of settings.
                TransferState.Failed(loggedFailure(e, R.string.backup_export_failed))
            }
        }
    }

    /**
     * Read a picked file and plan what importing it would do, without writing
     * anything. [confirmImportPreview] or [dismissImportPreview] end the flow this
     * starts.
     */
    fun previewImport(uri: Uri) {
        if (_transfer.value == TransferState.Busy) return
        _transfer.value = TransferState.Busy
        viewModelScope.launch {
            try {
                val text = withContext(Dispatchers.IO) { readText(uri) }
                previewText(text, isSnapshot = false)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                // Throwable for the same reason [confirmImportPreview] catches it, and
                // more so: this is where a picked file is first read and parsed, so an
                // OutOfMemoryError or a StackOverflowError from nested JSON surfaces
                // here first and should be a sentence on screen, not a crash.
                _transfer.value = TransferState.Failed(loggedFailure(t, R.string.backup_import_failed))
            }
        }
    }

    /**
     * Offer the snapshot Auto Backup left behind through the same preview dialog a
     * picked file goes through — [previewText] is the tail [previewImport] shares.
     *
     * A null read means the file vanished between the Restore button appearing and
     * the tap (deleted from under it, or never actually landed): treated as the
     * snapshot no longer being there, not as an import failure with nothing to blame.
     */
    fun previewSnapshotRestore() {
        if (_transfer.value == TransferState.Busy) return
        _transfer.value = TransferState.Busy
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) { snapshot.read() }
            if (text == null) {
                _snapshotFilePresent.value = false
                _transfer.value = TransferState.Failed(UiText.Res(R.string.backup_snapshot_gone))
                return@launch
            }
            try {
                previewText(text, isSnapshot = true)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _transfer.value = TransferState.Failed(loggedFailure(t, R.string.backup_import_failed))
            }
        }
    }

    /**
     * The shared tail of [previewImport] and [previewSnapshotRestore]: plan what
     * importing [text] would do and hand the result to the same confirmation dialog,
     * regardless of where the text came from.
     */
    private suspend fun previewText(text: String, isSnapshot: Boolean) {
        val plan = places.previewBackup(text)
        val sampleCodes = plan.apply.take(PREVIEW_SAMPLE_SIZE).map { it.code }
        pendingImportText = text
        pendingIsSnapshot = isSnapshot
        _importPreview.value = ImportPreview(plan, sampleCodes)
        _transfer.value = TransferState.Idle
    }

    /** The user confirmed the dialog [previewImport] opened. Applies the file held
     * since the preview, not a fresh read of the URI. */
    fun confirmImportPreview() {
        val text = pendingImportText ?: return
        // Busy means another transfer is still running: keep the dialog and the text so
        // the tap can be repeated, instead of silently discarding what was confirmed.
        if (_transfer.value == TransferState.Busy) return
        pendingImportText = null
        val isSnapshot = pendingIsSnapshot
        pendingIsSnapshot = false
        _importPreview.value = null
        _transfer.value = TransferState.Busy
        viewModelScope.launch {
            _transfer.value = try {
                // No snapshot-presence bookkeeping needed here: [snapshotAvailable]
                // already combines the file's presence with `places.statuses`, and a
                // successful import — from a snapshot restore or an ordinary file —
                // makes that flow non-empty on its own, which is what hides the row.
                val plan = places.importBackup(text)
                // Only restoring the snapshot itself claims it, so staging may refresh
                // it from here on. A generic file import says nothing about the
                // snapshot and must not release an unowned one.
                if (isSnapshot) {
                    withContext(Dispatchers.IO) { snapshot.markOwned() }
                    _snapshotOwned.value = true
                }
                TransferState.Done(importMessage(plan))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                // Throwable rather than Exception on purpose. The two failures a
                // picked file can actually cause here are Errors, not Exceptions:
                // OutOfMemoryError from a large file and StackOverflowError from
                // deeply nested JSON, which org.json parses recursively. [readText]'s
                // cap is what makes both unlikely; this is what keeps either from
                // being a crash instead of a sentence on screen. importBackup decodes
                // the text again rather than trusting the preview's plan, so this
                // arm is reachable here and not only in [previewImport].
                TransferState.Failed(loggedFailure(t, R.string.backup_import_failed))
            }
        }
    }

    /** The user dismissed the dialog [previewImport] opened. Nothing changes. */
    fun dismissImportPreview() {
        pendingImportText = null
        pendingIsSnapshot = false
        _importPreview.value = null
    }

    /**
     * Read a picked file, refusing anything absurdly large.
     *
     * A full export of all 252 places is around 50 kB, so the cap is ten times the
     * largest file this app can itself produce. It exists because the picker can hand
     * us any file at all, and reading a 2 GB video into a String would take the app
     * down with an OutOfMemoryError.
     *
     * The cap has to be this tight because the peak is several times the file: the
     * bytes buffered here, then a String of them (UTF-16, so double), then org.json's
     * object tree, which is larger again. An 8 MB cap — the previous value — could
     * still reach a small device's heap ceiling with all three alive at once, which
     * is the very thing the cap is for.
     */
    private fun readText(uri: Uri): String {
        val stream = resolver.openInputStream(uri)
            ?: throw TransferException(UiText.Res(R.string.backup_read_open_failed))
        stream.use { input ->
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                buffer.write(chunk, 0, read)
                if (buffer.size() > MAX_IMPORT_BYTES) {
                    throw TransferException(UiText.Res(R.string.backup_too_large))
                }
            }
            return buffer.toString(Charsets.UTF_8.name())
        }
    }

    companion object {
        private const val MAX_IMPORT_BYTES = 512 * 1024

        fun factory(
            settings: SettingsStore,
            places: PlaceRepository,
            resolver: ContentResolver,
            snapshot: CloudSnapshot,
            visaUpdates: VisaUpdateScheduling = VisaUpdateScheduling.None,
            advisoryUpdates: AdvisoryScheduling = AdvisoryScheduling.None,
            advisory: AdvisoryRepository? = null,
            clearDatasets: () -> Unit = {},
            beginReset: () -> Unit = {},
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                @Suppress("UNCHECKED_CAST")
                return SettingsViewModel(settings, places, resolver, snapshot, visaUpdates, advisoryUpdates = advisoryUpdates, advisory = advisory, clearDatasets = clearDatasets, beginReset = beginReset) as T
            }
        }
    }
}

// --- pure functions, unit-testable without Android ---------------------------

/**
 * Runs both refreshes, one after the other, each in its own guard: an exception from the
 * first becomes that side's failure and the second still runs, so neither can block or
 * mark failure of the other. Cancellation is the one thing that must propagate.
 */
internal suspend fun checkBoth(
    visa: suspend () -> VisaCheckOutcome,
    advisory: suspend () -> AdvisoryOutcome,
): VisaCheckState.Done {
    val visaOutcome = try {
        visa()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        VisaCheckOutcome.Unavailable
    }
    val advisoryOutcome = try {
        advisory()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AdvisoryOutcome.REJECTED
    }
    return VisaCheckState.Done(visaOutcome, advisoryOutcome)
}

/** How many affected place names the preview dialog names before falling back to
 * "and N more". Ten reads as a sample; the full list of up to 252 would not. */
internal const val PREVIEW_SAMPLE_SIZE = 10

/**
 * The Restore row shows when a snapshot file exists and either the local history is
 * empty (nothing to lose, the row's copy is true) or this install does not own the
 * file yet (staging is frozen until it is claimed, so it must stay claimable).
 */
internal fun shouldOfferSnapshotRestore(present: Boolean, owned: Boolean, historyEmpty: Boolean): Boolean =
    present && (historyEmpty || !owned)

/** The date shown in "Last backup: …", in the user's zone and locale; `null` for never. */
/** An export with no places and no removals backed nothing up, so it is not a "last backup". */
internal fun isWorthStamping(places: Int, removals: Int): Boolean = places > 0 || removals > 0

internal fun formatLastBackup(millis: Long?, zone: ZoneId, locale: Locale): String? =
    millis?.let {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
            .format(Instant.ofEpochMilli(it).atZone(zone))
    }

/** The Settings date line for the advisory data: the same age thresholds as the advisory card. */
internal fun advisoryDateLineRes(asOfMillis: Long, today: LocalDate, zone: ZoneId): Int =
    when (advisoryFreshness(Instant.ofEpochMilli(asOfMillis).atZone(zone).toLocalDate(), today)) {
        Freshness.OUTDATED -> R.string.settings_visa_advisory_as_of_old
        Freshness.VERY_OUTDATED -> R.string.settings_visa_advisory_as_of_very_old
        Freshness.FRESH, Freshness.UNKNOWN -> R.string.settings_visa_advisory_as_of
    }

internal fun exportMessage(places: Int, removals: Int): UiText {
    val placesText = UiText.Plural(R.plurals.backup_places, places, places)
    // Only mentioned when there are any: "and 0 removals" is noise, but silently
    // writing rows the user cannot see would be worse.
    if (removals == 0) return UiText.Res(R.string.backup_saved, placesText)
    return UiText.Res(
        R.string.backup_saved_with_removals,
        placesText,
        UiText.Plural(R.plurals.backup_removals, removals, removals),
    )
}

/** Up to five of [names], with a trailing "…" when there were more. */
private fun namedSample(names: List<String>): String =
    names.take(5).joinToString(", ") + if (names.size > 5) ", …" else ""

internal fun importMessage(plan: BackupMerge.Plan): UiText {
    // Each clause is its own sentence resource, joined at the end, so a translation
    // can reorder the words inside one but never has to split a sentence in two.
    val sentences = buildList<UiText> {
        val changed = plan.added + plan.updated
        if (changed == 0) {
            add(UiText.Res(R.string.backup_import_nothing))
        } else {
            add(
                when {
                    plan.updated == 0 -> UiText.Plural(R.plurals.backup_imported_new, plan.added, plan.added)
                    plan.added == 0 -> UiText.Plural(R.plurals.backup_imported_updated, plan.updated, plan.updated)
                    else -> UiText.Res(R.string.backup_imported_both, plan.added, plan.updated)
                },
            )
            if (plan.unchanged > 0) add(UiText.Res(R.string.backup_already_current, plan.unchanged))
        }
        if (plan.unknownCodes.isNotEmpty()) {
            // Worth naming rather than counting: an unknown code almost always means
            // the file came from a build with a different place list, and knowing
            // which ones were dropped is the only way to tell whether that matters.
            val n = plan.unknownCodes.size
            add(UiText.Plural(R.plurals.backup_skipped_codes, n, n, namedSample(plan.unknownCodes)))
        }
        if (plan.unknownStatuses.isNotEmpty()) {
            // Named for the same reason, and urgent for a different one: an unrecognised
            // status means the file was written by a newer build, so those places still
            // exist somewhere and the user needs to know this phone did not take them.
            // The count is rows and the list is distinct words, so "2 entries" with one
            // word named is normal rather than a bug.
            val n = plan.unknownStatuses.size
            val names = plan.unknownStatuses.distinct()
            val id = if (names.size == 1) R.plurals.backup_skipped_status_one_word
            else R.plurals.backup_skipped_status_many_words
            add(UiText.Plural(id, n, n, namedSample(names)))
        }
        if (plan.unreadableRows > 0) {
            // Nothing to name — a blank code or a missing timestamp carries no identity
            // worth showing — so this stays a bare count, unlike the two clauses above.
            add(UiText.Plural(R.plurals.backup_unreadable_rows, plan.unreadableRows, plan.unreadableRows))
        }
    }
    return sentences.reduce { acc, next -> UiText.Res(R.string.backup_sentence_join, acc, next) }
}

/**
 * An error whose message is already written for the user. Exceptions from the platform
 * carry English text of their own, which is shown as-is; the ones this class raises
 * itself are resources so that they follow the app's language.
 */
internal class TransferException(val text: UiText) : IOException()

internal fun failureText(t: Throwable, @StringRes fallback: Int): UiText = when {
    t is TransferException -> t.text
    t is BackupFormatException -> t.userText
    // The platform's message is English and written for developers, so it is not shown.
    else -> UiText.Res(fallback)
}

/**
 * The language picker's choices. Not stored in SettingsStore: Android keeps the
 * per-app locale itself, and the picker reads it back from AppCompat.
 */
internal enum class AppLanguage(val tag: String) {
    SYSTEM(""),
    ENGLISH("en"),
    GERMAN("de"),
    RUSSIAN("ru");

    companion object {
        /**
         * Maps the language tags of the current application locales ("" when unset,
         * possibly "de-DE") onto an option. A language the picker does not offer, whether
         * chosen in the system's own screen or picked here in an earlier version that shipped
         * Spanish, French, Portuguese or Ukrainian, reads as [SYSTEM].
         */
        fun fromTags(tags: String): AppLanguage {
            val language = tags.substringBefore(',').substringBefore('-').lowercase()
            return entries.firstOrNull { it != SYSTEM && it.tag == language } ?: SYSTEM
        }

        /**
         * True when AppCompat still holds a per-app locale this build has no strings for. Left
         * alone it would pin the app to English even on a German phone, so the app clears it at
         * startup and the system language (or English, when that is not shipped) applies.
         */
        /** [tags] if this build has strings for them, else "" (the system language), for the widget. */
        fun supportedTags(tags: String): String = if (fromTags(tags) == SYSTEM) "" else tags

        fun isStale(tags: String): Boolean = tags.isNotBlank() && fromTags(tags) == SYSTEM
    }
}

/** How much validity a passport has left, measured from today with no per-country rules. */
enum class ExpiryStatus { GOOD, WATCH, RENEW }

/**
 * Calendar months via [LocalDate.plusMonths], not a day count, so month ends and leap years come
 * out right. 9 months or more is [ExpiryStatus.GOOD], 6 up to but excluding 9 is WATCH, and anything
 * less, including expired or expiring today, is RENEW. [today] is passed in so the answer is
 * testable and never reads the clock itself.
 */
internal fun expiryStatus(expiry: LocalDate, today: LocalDate): ExpiryStatus = when {
    !today.plusMonths(9).isAfter(expiry) -> ExpiryStatus.GOOD
    !today.plusMonths(6).isAfter(expiry) -> ExpiryStatus.WATCH
    else -> ExpiryStatus.RENEW
}

/**
 * Whether a passport expiring on [expiry] covers the destination's own [rule] for a trip starting
 * [today], taking today as the arrival day (a conservative stand-in: a later trip needs more). Months go
 * through [LocalDate.plusMonths], days through [LocalDate.plusDays]; the passport must be valid up to
 * and including the last required day. The rule's arrival or departure basis does not change the
 * answer here, since no trip length is known.
 */
internal fun expiryCoversRule(expiry: LocalDate, rule: PassportValidity, today: LocalDate): Boolean {
    val needed = if (rule.inDays) today.plusDays(rule.n.toLong()) else today.plusMonths(rule.n.toLong())
    return !expiry.isBefore(needed)
}

/** [items] with the most urgent first; equal statuses keep their given order. */
internal fun <T> worstFirst(items: List<T>, status: (T) -> ExpiryStatus): List<T> =
    items.sortedByDescending { status(it) }

/** The expiry date as shown next to the status, in the user's locale. */
internal fun formatExpiryDate(date: LocalDate, locale: Locale): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(date)

/** The date picker's timestamp for [date]: UTC midnight, whatever the device's zone. */
internal fun toPickerMillis(date: LocalDate): Long = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

/** The date the user tapped, from the picker's UTC-midnight timestamp. */
internal fun fromPickerMillis(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

/**
 * How many of the niche passport options (second passport, travel partner, expiry dates) are set,
 * for the collapsed "More passport options" header: a closed expander must not hide that something
 * inside it is in effect. An expiry counts only while its passport is still set, as the rows do.
 */
internal fun passportExtrasCount(
    primary: String?,
    second: String?,
    partner: String?,
    primaryExpiry: LocalDate?,
    secondExpiry: LocalDate?,
): Int = listOf(
    second,
    partner,
    primaryExpiry.takeIf { primary != null },
    secondExpiry.takeIf { second != null && second != primary },
).count { it != null }

/**
 * How many of the Advanced settings differ from their default, for the collapsed header: a closed
 * expander must not hide that haptics are off, the theme is pure black, units are forced or the map
 * background is not the default. Pure black counts only while it is set, whatever the current theme.
 */
internal fun advancedChangedCount(
    haptics: Boolean,
    pureBlack: Boolean,
    units: UnitPreference,
    base: MapBase,
): Int = listOf(!haptics, pureBlack, units != UnitPreference.AUTOMATIC, base != MapBase.DEFAULT).count { it }

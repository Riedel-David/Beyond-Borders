package com.riedel.beyondborders.settings

import android.content.Context
import androidx.core.content.edit
import com.riedel.beyondborders.core.Uuid
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Which of the user's own passports an expiry date belongs to. The travel partner's is not one. */
enum class PassportSlot { PRIMARY, SECOND }

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * Which places count towards the passport's denominator — the most-argued number
 * in this hobby, and the one people compare with friends. [Place.unMember] and
 * [Place.uninhabited] already carry everything needed to answer it; this only
 * picks which one, if any, to filter by.
 */
enum class Denominator { ALL, UN_MEMBER, INHABITED }

/**
 * Where the "rate us on Google Play" prompt stands. [asksCount] is how many times the
 * user has answered it, [lastAskedAtMs] when they last did (0 = never), and [done]
 * means they will not be asked again — they rated, said no, or ran out of asks.
 */
data class ReviewState(val asksCount: Int = 0, val lastAskedAtMs: Long = 0L, val done: Boolean = false)

/**
 * Preferences, on plain SharedPreferences.
 *
 * DataStore would be the modern choice, but the only stable release is behind an
 * alpha and it buys us nothing here: this is a handful of scalars read once at
 * startup, and SharedPreferences already loads them off the main thread and
 * commits asynchronously. Revisit if settings ever grow beyond scalars.
 */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(SETTINGS_FILE, Context.MODE_PRIVATE)

    /**
     * A second file for one value, because Auto Backup excludes *files*, not keys.
     *
     * [deviceId] must not travel to a new phone (see below) while the theme and the
     * map colours should, and one shared file cannot be both — so this one is named
     * in `backup_rules.xml` and `data_extraction_rules.xml` as the only thing a
     * backup leaves behind.
     */
    private val devicePrefs = context.getSharedPreferences(DEVICE_FILE, Context.MODE_PRIVATE)

    private val _themeMode = MutableStateFlow(
        runCatching { ThemeMode.valueOf(prefs.getString(KEY_THEME, null) ?: "") }
            .getOrDefault(ThemeMode.SYSTEM)
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _mapColors = MutableStateFlow(
        MapColors.parse(
            visited = prefs.getString(KEY_HUE_VISITED, null),
            lived = prefs.getString(KEY_HUE_LIVED, null),
            wishlist = prefs.getString(KEY_HUE_WISHLIST, null),
        )
    )
    val mapColors: StateFlow<MapColors> = _mapColors.asStateFlow()

    private val _mapBase = MutableStateFlow(
        runCatching { MapBase.valueOf(prefs.getString(KEY_MAP_BASE, null) ?: "") }
            .getOrDefault(MapBase.DEFAULT)
    )
    val mapBase: StateFlow<MapBase> = _mapBase.asStateFlow()

    private val _denominator = MutableStateFlow(
        runCatching { Denominator.valueOf(prefs.getString(KEY_DENOMINATOR, null) ?: "") }
            .getOrDefault(Denominator.UN_MEMBER)
    )
    val denominator: StateFlow<Denominator> = _denominator.asStateFlow()

    private val _hapticsEnabled = MutableStateFlow(prefs.getBoolean(KEY_HAPTICS, true))
    val hapticsEnabled: StateFlow<Boolean> = _hapticsEnabled.asStateFlow()

    private val _pureBlack = MutableStateFlow(prefs.getBoolean(KEY_PURE_BLACK, false))
    val pureBlack: StateFlow<Boolean> = _pureBlack.asStateFlow()

    private val _hasSeenWelcome = MutableStateFlow(prefs.getBoolean(KEY_HAS_SEEN_WELCOME, false))
    val hasSeenWelcome: StateFlow<Boolean> = _hasSeenWelcome.asStateFlow()

    /** Null until the user picks one, on the welcome screen or later in Settings; it stays
     * null if the welcome screen is skipped — no silent
     * default, per the welcome screen's own promise that a choice never made
     * never quietly resolves to DE. */
    private val _nationality = MutableStateFlow(prefs.getString(KEY_NATIONALITY, null))
    val nationality: StateFlow<String?> = _nationality.asStateFlow()

    fun setNationality(value: String) {
        _nationality.value = value
        refreshExpiry()
        prefs.edit { putString(KEY_NATIONALITY, value) }
        dropPartnerIfOwn(value)
    }

    private val _secondNationality = MutableStateFlow(prefs.getString(KEY_SECOND_NATIONALITY, null))
    val secondNationality: StateFlow<String?> = _secondNationality.asStateFlow()

    fun setSecondNationality(value: String?) {
        // Removing the second passport is deliberate: its date goes too (unless the primary is the
        // same country), so re-adding it later does not resurrect an old expiry.
        val removed = if (value == null) _secondNationality.value else null
        if (removed != null && removed != _nationality.value) {
            expiryByCountry.value = expiryByCountry.value - removed
            prefs.edit { remove(KEY_EXPIRY_PREFIX + removed) }
        }
        _secondNationality.value = value
        refreshExpiry()
        dropPartnerIfOwn(value)
        prefs.edit {
            if (value != null) {
                putString(KEY_SECOND_NATIONALITY, value)
            } else {
                remove(KEY_SECOND_NATIONALITY)
            }
        }
    }

    // Optional expiry dates, keyed by country code so a date stays with its passport however the
    // two slots are swapped, undone or emptied. Kept on this device only: not in the backup
    // export, so a restore never brings one back. One prefs entry per country, ISO yyyy-MM-dd;
    // an unparseable value reads as unset. Entries for a country held in neither slot are dropped
    // here, so none linger. (resetAll removes every key outside KEPT_KEYS, these included.)
    private val expiryByCountry = MutableStateFlow(readExpiries())
    private val _primaryExpiry = MutableStateFlow<LocalDate?>(null)
    private val _secondExpiry = MutableStateFlow<LocalDate?>(null)

    init {
        val held = setOfNotNull(_nationality.value, _secondNationality.value)
        val stale = prefs.all.keys.filter { it.startsWith(KEY_EXPIRY_PREFIX) && it.removePrefix(KEY_EXPIRY_PREFIX) !in held }
        if (stale.isNotEmpty()) prefs.edit { stale.forEach { remove(it) } }
        expiryByCountry.value = expiryByCountry.value.filterKeys { it in held }
        refreshExpiry()
    }

    /** The date for the country currently in [slot]. */
    fun passportExpiry(slot: PassportSlot): StateFlow<LocalDate?> =
        (if (slot == PassportSlot.PRIMARY) _primaryExpiry else _secondExpiry).asStateFlow()

    /** Sets the date for the country currently in [slot]; does nothing when the slot is empty. */
    fun setPassportExpiry(slot: PassportSlot, date: LocalDate?) {
        val code = (if (slot == PassportSlot.PRIMARY) _nationality else _secondNationality).value ?: return
        expiryByCountry.value = if (date != null) expiryByCountry.value + (code to date) else expiryByCountry.value - code
        prefs.edit {
            if (date != null) putString(KEY_EXPIRY_PREFIX + code, date.toString()) else remove(KEY_EXPIRY_PREFIX + code)
        }
        refreshExpiry()
    }

    private fun refreshExpiry() {
        _primaryExpiry.value = _nationality.value?.let { expiryByCountry.value[it] }
        _secondExpiry.value = _secondNationality.value?.let { expiryByCountry.value[it] }
    }

    private fun readExpiries(): Map<String, LocalDate> =
        prefs.all.mapNotNull { (key, value) ->
            if (!key.startsWith(KEY_EXPIRY_PREFIX)) return@mapNotNull null
            val date = (value as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            date?.let { key.removePrefix(KEY_EXPIRY_PREFIX) to it }
        }.toMap()

    /** A partner who now shares the user's passport is no partner; clear it here so Settings
     * never shows one the rest of the app silently ignores. */
    private fun dropPartnerIfOwn(own: String?) {
        val kept = partnerAfterOwnChange(_partnerNationality.value, own)
        if (kept != _partnerNationality.value) setPartnerNationality(kept)
    }

    /** The travel partner's passport, kept apart from [secondNationality]: that one is the
     * user's own dual nationality (best of two), this one is someone else's (worst of two). */
    private val _partnerNationality = MutableStateFlow(prefs.getString(KEY_PARTNER_NATIONALITY, null))
    val partnerNationality: StateFlow<String?> = _partnerNationality.asStateFlow()

    fun setPartnerNationality(value: String?) {
        _partnerNationality.value = value
        prefs.edit {
            if (value != null) {
                putString(KEY_PARTNER_NATIONALITY, value)
            } else {
                remove(KEY_PARTNER_NATIONALITY)
            }
        }
    }

    fun setHasSeenWelcome() {
        _hasSeenWelcome.value = true
        prefs.edit { putBoolean(KEY_HAS_SEEN_WELCOME, true) }
    }

    /** Part of the emergency reset: back to a first-run app. Passports, theme and map
     * colours go with the trips, because "Delete everything" has to mean everything;
     * the welcome screen then shows again, and its "nothing leaves this phone" pitch
     * is true again from a blank slate. Only [deviceId] survives, in its own file —
     * it is an install id, not something the user entered. The three review keys also
     * survive, deliberately: the user has already answered the rating prompt, and wiping
     * their data is not a reason to ask again. So do the three visa-update keys: they
     * describe reference data, not the user's data. */
    fun resetAll() {
        _themeMode.value = ThemeMode.SYSTEM
        _mapColors.value = MapColors.parse(visited = null, lived = null, wishlist = null)
        _mapBase.value = MapBase.DEFAULT
        _denominator.value = Denominator.UN_MEMBER
        _hapticsEnabled.value = true
        _pureBlack.value = false
        _vaccinesCollapsed.value = VACCINES_COLLAPSED_DEFAULT
        _hasSeenWelcome.value = false
        _nationality.value = null
        _secondNationality.value = null
        _partnerNationality.value = null
        expiryByCountry.value = emptyMap()
        _primaryExpiry.value = null
        _secondExpiry.value = null
        _collapsedHeaders.value = emptySet()
        _seenAchievements.value = null
        _lastBackupAt.value = null
        _vaccines.value = emptySet()
        _unitPreference.value = UnitPreference.AUTOMATIC
        _unitSystem.value = resolveUnitSystem(UnitPreference.AUTOMATIC, Locale.getDefault())
        // Not clear(): the review answer survives "Delete everything". The user has
        // already told us whether they want to be asked, and wiping the data is not a
        // reason to ask again.
        prefs.edit { prefs.all.keys.filter { it !in KEPT_KEYS }.forEach { remove(it) } }
    }

    private val _reviewState = MutableStateFlow(
        ReviewState(
            asksCount = prefs.getInt(KEY_REVIEW_ASKS, 0),
            lastAskedAtMs = prefs.getLong(KEY_REVIEW_LAST_ASKED, 0L),
            done = prefs.getBoolean(KEY_REVIEW_DONE, false),
        )
    )

    /** Written only by [setReviewState] (the prompt's buttons), read by the cold-start
     * eligibility check, never cleared: [resetAll] skips these keys, and the file is
     * outside the JSON export. */
    val reviewState: StateFlow<ReviewState> = _reviewState.asStateFlow()

    fun setReviewState(state: ReviewState) {
        _reviewState.value = state
        prefs.edit {
            putInt(KEY_REVIEW_ASKS, state.asksCount)
            putLong(KEY_REVIEW_LAST_ASKED, state.lastAskedAtMs)
            putBoolean(KEY_REVIEW_DONE, state.done)
        }
    }

    private val _visaAutoUpdate = MutableStateFlow(prefs.getBoolean(KEY_VISA_AUTO_UPDATE, true))

    /** Whether the weekly visa-data check is scheduled. Survives [resetAll]. */
    val visaAutoUpdate: StateFlow<Boolean> = _visaAutoUpdate.asStateFlow()

    fun setVisaAutoUpdate(enabled: Boolean) {
        _visaAutoUpdate.value = enabled
        prefs.edit { putBoolean(KEY_VISA_AUTO_UPDATE, enabled) }
    }

    /**
     * Newest visa manifest `generatedAt` ever accepted (ISO instant); null = none yet. Survives
     * [resetAll] so a reset cannot reopen the replay window. Clearing app data or reinstalling
     * loses it, and replay protection then falls back to the 90-day bound alone. Only runUpdate
     * writes it, through [performVisaUpdate].
     */
    fun visaHighestGeneratedAt(): String? = prefs.getString(KEY_VISA_HIGHEST_GENERATED_AT, null)

    @Synchronized
    fun setVisaHighestGeneratedAt(value: String) {
        // Keeps the max: the worker and "Check now" can race, and the mark must never move back.
        val current = prefs.getString(KEY_VISA_HIGHEST_GENERATED_AT, null)
            ?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val new = runCatching { Instant.parse(value) }.getOrNull() ?: return
        if (current == null || new.isAfter(current)) prefs.edit { putString(KEY_VISA_HIGHEST_GENERATED_AT, new.toString()) }
    }

    /**
     * Newest reference-data (datasets.json) manifest `generatedAt` ever accepted; null = none yet. Unlike
     * the visa mark this one is NOT in [KEPT_KEYS]: "Delete everything" also deletes the downloaded files
     * it guarded, and starting over from the bundled copy must let the next manifest in. It is only ever
     * cleared there, never because a read came out empty.
     */
    fun datasetsHighestGeneratedAt(): String? = prefs.getString(KEY_DATASETS_HIGHEST_GENERATED_AT, null)

    @Synchronized
    fun setDatasetsHighestGeneratedAt(value: String) {
        val current = prefs.getString(KEY_DATASETS_HIGHEST_GENERATED_AT, null)
            ?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val new = runCatching { Instant.parse(value) }.getOrNull() ?: return
        if (current == null || new.isAfter(current)) prefs.edit { putString(KEY_DATASETS_HIGHEST_GENERATED_AT, new.toString()) }
    }

    /**
     * Stable per-install id, stamped onto every row we write.
     *
     * A future sync feature needs to tell "this device already knows about that
     * edit" from "another device made this edit" without a user account, so the id
     * is generated on first launch and never leaves the device except inside sync
     * payloads. It is not tied to any hardware identifier.
     *
     * *Per install* is the whole point, so a restore onto a second phone has to land
     * on a new one. Two installs sharing an id would each treat the other's writes as
     * its own and skip them — every edit made on the new phone silently ignored by the
     * old one, on the one table in the app that cannot be re-fetched.
     *
     * An upgrade from the build where this lived in the settings file deletes the old
     * key rather than adopting its value, and gets a new id. Adopting it would read
     * the same way on a restored phone as on an upgraded one — every backup taken so
     * far has the old key in it, so the fallback that kept an upgrade's id stable
     * would hand a restore the id it must not have, which is the whole bug. Losing
     * continuity costs nothing today: the id is a stamp on rows we write, and nothing
     * reads it back.
     */
    val deviceId: String = devicePrefs.getString(KEY_DEVICE_ID, null)
        ?: Uuid.v7().also {
            devicePrefs.edit { putString(KEY_DEVICE_ID, it) }
            prefs.edit { remove(KEY_DEVICE_ID) }
        }

    /**
     * Collapsed passport section headers, e.g. "CONTINENT:Europe".
     *
     * Prefixed with the grouping's name so a header collapsed under "By continent"
     * does not, by coincidence of the same string, also collapse under "By region"
     * or "A-Z" — three groupings share one key rather than needing three.
     */
    private val _collapsedHeaders = MutableStateFlow(
        // Copied: getStringSet's return value is documented as not safe to hold onto or
        // mutate, because SharedPreferences may hand back its own instance.
        prefs.getStringSet(KEY_COLLAPSED_HEADERS, emptySet())?.toSet() ?: emptySet()
    )
    val collapsedHeaders: StateFlow<Set<String>> = _collapsedHeaders.asStateFlow()

    fun setCollapsedHeaders(headers: Set<String>) {
        _collapsedHeaders.value = headers
        prefs.edit { putStringSet(KEY_COLLAPSED_HEADERS, headers) }
    }

    private val _lastBackupAt = MutableStateFlow(
        if (prefs.contains(KEY_LAST_BACKUP_AT)) prefs.getLong(KEY_LAST_BACKUP_AT, 0L) else null
    )

    /** Epoch millis of the last manual export that actually succeeded; `null` means never.
     * Not Auto Backup's snapshot and not an import, and it lives in the excluded settings
     * file, so a restored phone honestly says "never". */
    val lastBackupAt: StateFlow<Long?> = _lastBackupAt.asStateFlow()

    fun setLastBackupAt(millis: Long) {
        _lastBackupAt.value = millis
        prefs.edit { putLong(KEY_LAST_BACKUP_AT, millis) }
    }

    /**
     * Ids of badges the Stats screen has already shown, so "recently unlocked" and the
     * one-time celebration only cover what is new. `null` means never seeded, which is
     * not the same as empty: settings are excluded from Auto Backup, so a restored phone
     * starts at null and Stats seeds it with what is already unlocked instead of
     * celebrating a whole backup's worth. Only Stats writes it, only [resetAll] clears it,
     * and ids are never removed.
     */
    private val _seenAchievements = MutableStateFlow(
        if (prefs.contains(KEY_SEEN_ACHIEVEMENTS)) {
            prefs.getStringSet(KEY_SEEN_ACHIEVEMENTS, emptySet())?.toSet() ?: emptySet()
        } else null
    )
    val seenAchievements: StateFlow<Set<String>?> = _seenAchievements.asStateFlow()

    fun setSeenAchievements(ids: Set<String>) {
        _seenAchievements.value = ids
        prefs.edit { putStringSet(KEY_SEEN_ACHIEVEMENTS, ids) }
    }

    /**
     * Vaccines the user has ticked in Settings. Health data, so it stays on this device:
     * the settings file is excluded from Auto Backup and device transfer (backup_rules.xml,
     * data_extraction_rules.xml, guarded by BackupRulesTest), it is not in the JSON export
     * or the staged cloud snapshot (both are built from the places only), and [resetAll]
     * removes the key because it is not in [KEPT_KEYS]. Only Settings writes it; the
     * country sheet reads it. No "empty means clean up" rule touches it.
     */
    private val _vaccines = MutableStateFlow(parseVaccines(prefs.getStringSet(KEY_VACCINES, null)))
    val vaccines: StateFlow<Set<VaccineId>> = _vaccines.asStateFlow()

    fun setVaccine(id: VaccineId, held: Boolean) {
        val next = withVaccine(_vaccines.value, id, held)
        _vaccines.value = next
        // An empty set removes the key rather than leaving an empty entry behind.
        prefs.edit { if (next.isEmpty()) remove(KEY_VACCINES) else putStringSet(KEY_VACCINES, encodeVaccines(next)) }
    }

    /**
     * Metric or imperial for the weather section. [unitPreference] is what Settings shows
     * (an absent key is Automatic); [unitSystem] is what the country sheet reads, resolved
     * against the phone's region when the store is built (app start) and when the preference
     * changes, not when the phone's region changes while the app runs. Only Settings
     * writes it; [resetAll] removes the key (it is a display setting like the theme, not in
     * [KEPT_KEYS]) and sets both flows back to Automatic.
     */
    private val _unitPreference = MutableStateFlow(parseUnitPreference(prefs.getString(KEY_UNIT_SYSTEM, null)))
    val unitPreference: StateFlow<UnitPreference> = _unitPreference.asStateFlow()
    private val _unitSystem = MutableStateFlow(resolveUnitSystem(_unitPreference.value, Locale.getDefault()))
    val unitSystem: StateFlow<UnitSystem> = _unitSystem.asStateFlow()

    fun setUnitPreference(value: UnitPreference) {
        _unitPreference.value = value
        _unitSystem.value = resolveUnitSystem(value, Locale.getDefault())
        prefs.edit { if (value == UnitPreference.AUTOMATIC) remove(KEY_UNIT_SYSTEM) else putString(KEY_UNIT_SYSTEM, value.name) }
    }

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        prefs.edit { putString(KEY_THEME, mode.name) }
    }

    fun setMapBase(base: MapBase) {
        _mapBase.value = base
        prefs.edit { putString(KEY_MAP_BASE, base.name) }
    }

    fun setDenominator(value: Denominator) {
        _denominator.value = value
        prefs.edit { putString(KEY_DENOMINATOR, value.name) }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        _hapticsEnabled.value = enabled
        prefs.edit { putBoolean(KEY_HAPTICS, enabled) }
    }

    /**
     * Whether the Vaccinations section is folded away. One flag for the whole app, not per country and
     * not per screen: the country sheet and the passport list both read it, so folding it in one folds
     * it in the other. Folded until the user opens it. A plain UI preference like [pureBlack]: it lives
     * in the settings file (so it survives a restart, and, like the rest of that file, is not in Auto
     * Backup or the JSON export), and [resetAll] removes the key because it is not in [KEPT_KEYS], which
     * puts it back to folded. Nothing deletes it for being "empty"; absent just reads as the default.
     */
    private val _vaccinesCollapsed = MutableStateFlow(prefs.getBoolean(KEY_VACCINES_COLLAPSED, VACCINES_COLLAPSED_DEFAULT))
    val vaccinesCollapsed: StateFlow<Boolean> = _vaccinesCollapsed.asStateFlow()

    fun setVaccinesCollapsed(collapsed: Boolean) {
        _vaccinesCollapsed.value = collapsed
        prefs.edit { putBoolean(KEY_VACCINES_COLLAPSED, collapsed) }
    }

    fun setPureBlack(enabled: Boolean) {
        _pureBlack.value = enabled
        prefs.edit { putBoolean(KEY_PURE_BLACK, enabled) }
    }

    /**
     * Repaint one status. The other two follow, because [MapColors.with] swaps.
     *
     * All three keys are written every time even though one slot was asked for: the
     * swap can move a hue the user did not touch, and a partial write would leave
     * two statuses sharing a colour on the next launch — the one state the model
     * refuses to represent.
     */
    fun setMapHue(slot: MapSlot, hue: MapHue) {
        val next = _mapColors.value.with(slot, hue)
        if (next == _mapColors.value) return
        _mapColors.value = next
        prefs.edit {
            putString(KEY_HUE_VISITED, next.visited.name)
            putString(KEY_HUE_LIVED, next.lived.name)
            putString(KEY_HUE_WISHLIST, next.wishlist.name)
        }
    }

    /**
     * Back to the shipped palette.
     *
     * The keys are removed rather than written with the default names, so a later
     * build that changes what the default is picks the new one up instead of being
     * stuck with today's answer frozen into a preference file.
     */
    fun resetMapColors() {
        _mapColors.value = MapColors.DEFAULT
        prefs.edit {
            remove(KEY_HUE_VISITED)
            remove(KEY_HUE_LIVED)
            remove(KEY_HUE_WISHLIST)
        }
    }

    internal companion object {
        const val SETTINGS_FILE = "beyondborders.settings"

        /** Named in both backup rule files; renaming it here means renaming it there. */
        const val DEVICE_FILE = "beyondborders.device"

        const val KEY_THEME = "theme_mode"
        const val KEY_MAP_BASE = "map_base"
        const val KEY_DENOMINATOR = "denominator"
        const val KEY_HAPTICS = "haptics_enabled"
        const val KEY_PURE_BLACK = "pure_black"
        const val KEY_VACCINES_COLLAPSED = "vaccines_collapsed"
        const val VACCINES_COLLAPSED_DEFAULT = true
        const val KEY_HAS_SEEN_WELCOME = "has_seen_welcome"
        const val KEY_NATIONALITY = "nationality"
        const val KEY_SECOND_NATIONALITY = "second_nationality"
        const val KEY_PARTNER_NATIONALITY = "partner_nationality"
        const val KEY_EXPIRY_PREFIX = "passport_expiry_"
        const val KEY_COLLAPSED_HEADERS = "collapsed_headers"
        const val KEY_VACCINES = "vaccines_held"
        const val KEY_UNIT_SYSTEM = "unit_system"
        const val KEY_SEEN_ACHIEVEMENTS = "seen_achievements"
        const val KEY_LAST_BACKUP_AT = "last_backup_at"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_REVIEW_ASKS = "review_asks"
        const val KEY_REVIEW_LAST_ASKED = "review_last_asked"
        const val KEY_REVIEW_DONE = "review_done"
        val REVIEW_KEYS = setOf(KEY_REVIEW_ASKS, KEY_REVIEW_LAST_ASKED, KEY_REVIEW_DONE)
        const val KEY_VISA_AUTO_UPDATE = "visa_auto_update"
        const val KEY_VISA_HIGHEST_GENERATED_AT = "visa_highest_generated_at"
        const val KEY_DATASETS_HIGHEST_GENERATED_AT = "datasets_highest_generated_at"
        val VISA_KEYS = setOf(KEY_VISA_AUTO_UPDATE, KEY_VISA_HIGHEST_GENERATED_AT)

        /** What [resetAll] leaves in place. */
        val KEPT_KEYS = REVIEW_KEYS + VISA_KEYS
        const val KEY_HUE_VISITED = "map_hue_visited"
        const val KEY_HUE_LIVED = "map_hue_lived"
        const val KEY_HUE_WISHLIST = "map_hue_wishlist"
    }
}

/** The stored partner after the user's own passport became [own]: dropped when they are the same. */
internal fun partnerAfterOwnChange(partner: String?, own: String?): String? =
    if (partner != null && partner == own) null else partner

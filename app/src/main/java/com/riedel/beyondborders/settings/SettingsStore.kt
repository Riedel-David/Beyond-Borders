package com.riedel.beyondborders.settings

import android.content.Context
import androidx.core.content.edit
import com.riedel.beyondborders.core.Uuid
import java.time.Instant
import java.time.LocalDate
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
        carryExpiry(PassportSlot.PRIMARY, value)
        _nationality.value = value
        prefs.edit { putString(KEY_NATIONALITY, value) }
        dropPartnerIfOwn(value)
    }

    private val _secondNationality = MutableStateFlow(prefs.getString(KEY_SECOND_NATIONALITY, null))
    val secondNationality: StateFlow<String?> = _secondNationality.asStateFlow()

    fun setSecondNationality(value: String?) {
        carryExpiry(PassportSlot.SECOND, value)
        _secondNationality.value = value
        dropPartnerIfOwn(value)
        prefs.edit {
            if (value != null) {
                putString(KEY_SECOND_NATIONALITY, value)
            } else {
                remove(KEY_SECOND_NATIONALITY)
            }
        }
    }

    // Optional expiry dates, kept on this device only: not in the backup export, so a restore
    // never brings one back. Stored as ISO yyyy-MM-dd; an unparseable value reads as unset.
    private val _primaryExpiry = MutableStateFlow(readExpiry(KEY_EXPIRY_PRIMARY))
    private val _secondExpiry = MutableStateFlow(readExpiry(KEY_EXPIRY_SECOND))

    fun passportExpiry(slot: PassportSlot): StateFlow<LocalDate?> =
        (if (slot == PassportSlot.PRIMARY) _primaryExpiry else _secondExpiry).asStateFlow()

    fun setPassportExpiry(slot: PassportSlot, date: LocalDate?) {
        val (flow, key) = when (slot) {
            PassportSlot.PRIMARY -> _primaryExpiry to KEY_EXPIRY_PRIMARY
            PassportSlot.SECOND -> _secondExpiry to KEY_EXPIRY_SECOND
        }
        flow.value = date
        prefs.edit { if (date != null) putString(key, date.toString()) else remove(key) }
    }

    /** Set when a swap's first step parked a date on the slot that still holds the old country:
     * (slot, the country that date belongs to), so the second step keeps it instead of clearing. */
    private var swapPending: Pair<PassportSlot, String>? = null

    /**
     * Moves the expiry dates for [slot] about to change to [new]. A different country is a
     * different document, so its date is cleared; but when [new] is the other slot's country the
     * user is swapping the two, so the dates trade places (the displaced one is parked until the
     * other slot is set to the country it belongs to). Whichever slot is set first, the end state
     * of a full swap is the same.
     */
    private fun carryExpiry(slot: PassportSlot, new: String?) {
        val otherSlot = if (slot == PassportSlot.PRIMARY) PassportSlot.SECOND else PassportSlot.PRIMARY
        val own = if (slot == PassportSlot.PRIMARY) _nationality.value else _secondNationality.value
        val other = if (slot == PassportSlot.PRIMARY) _secondNationality.value else _nationality.value
        val pending = swapPending
        swapPending = null
        when {
            new != null && new == own -> Unit
            new != null && new == other -> {
                val ownDate = passportExpiry(slot).value
                val otherDate = passportExpiry(otherSlot).value
                setPassportExpiry(slot, otherDate)
                setPassportExpiry(otherSlot, ownDate)
                if (own != null) swapPending = otherSlot to own
            }
            new != null && pending == (slot to new) -> Unit
            shouldClearExpiry(own, new) -> setPassportExpiry(slot, null)
        }
    }

    private fun readExpiry(key: String): LocalDate? =
        prefs.getString(key, null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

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
        _hasSeenWelcome.value = false
        _nationality.value = null
        _secondNationality.value = null
        _partnerNationality.value = null
        _primaryExpiry.value = null
        _secondExpiry.value = null
        _collapsedHeaders.value = emptySet()
        _seenAchievements.value = null
        _lastBackupAt.value = null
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

    private val _visaLastCheckAt = MutableStateFlow(
        if (prefs.contains(KEY_VISA_LAST_CHECK_AT)) prefs.getLong(KEY_VISA_LAST_CHECK_AT, 0L) else null
    )

    /** Epoch millis of the last visa check that reached and understood the manifest; null = never. */
    val visaLastCheckAt: StateFlow<Long?> = _visaLastCheckAt.asStateFlow()

    fun setVisaLastCheckAt(millis: Long) {
        _visaLastCheckAt.value = millis
        prefs.edit { putLong(KEY_VISA_LAST_CHECK_AT, millis) }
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
        const val KEY_HAS_SEEN_WELCOME = "has_seen_welcome"
        const val KEY_NATIONALITY = "nationality"
        const val KEY_SECOND_NATIONALITY = "second_nationality"
        const val KEY_PARTNER_NATIONALITY = "partner_nationality"
        const val KEY_EXPIRY_PRIMARY = "passport_expiry_primary"
        const val KEY_EXPIRY_SECOND = "passport_expiry_second"
        const val KEY_COLLAPSED_HEADERS = "collapsed_headers"
        const val KEY_SEEN_ACHIEVEMENTS = "seen_achievements"
        const val KEY_LAST_BACKUP_AT = "last_backup_at"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_REVIEW_ASKS = "review_asks"
        const val KEY_REVIEW_LAST_ASKED = "review_last_asked"
        const val KEY_REVIEW_DONE = "review_done"
        val REVIEW_KEYS = setOf(KEY_REVIEW_ASKS, KEY_REVIEW_LAST_ASKED, KEY_REVIEW_DONE)
        const val KEY_VISA_AUTO_UPDATE = "visa_auto_update"
        const val KEY_VISA_LAST_CHECK_AT = "visa_last_check_at"
        const val KEY_VISA_HIGHEST_GENERATED_AT = "visa_highest_generated_at"
        val VISA_KEYS = setOf(KEY_VISA_AUTO_UPDATE, KEY_VISA_LAST_CHECK_AT, KEY_VISA_HIGHEST_GENERATED_AT)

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

/** A different country, or none, is a different document, so its expiry date must not carry over. */
internal fun shouldClearExpiry(current: String?, new: String?): Boolean = new == null || new != current

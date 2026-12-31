package com.riedel.beyondborders.ui.places

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.riedel.beyondborders.core.Haptics
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.place.PlaceRepository
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.data.place.localizePlaces
import com.riedel.beyondborders.data.visa.VisaBand
import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.data.visa.VisaRepository
import com.riedel.beyondborders.data.visa.VisaRequirement
import com.riedel.beyondborders.data.visa.band
import com.riedel.beyondborders.settings.PassportSlot
import com.riedel.beyondborders.settings.SettingsStore
import com.riedel.beyondborders.settings.VaccineId
import com.riedel.beyondborders.ui.UiText
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The single source of truth for both the map and the passport list.
 *
 * Shared rather than one ViewModel per tab, so that marking a country on the map
 * and seeing it appear in the list is not a synchronisation problem — there is
 * only ever one copy of the state.
 */
class PlacesViewModel(
    private val repo: PlaceRepository,
    private val visaRepo: VisaRepository,
    private val settings: SettingsStore,
    private val haptics: Haptics,
) : ViewModel() {

    /**
     * Kept here because switching tabs destroys the MapView, and with it the camera:
     * without this, zooming into the Balkans, glancing at the passport list and
     * coming back put the user out over the Atlantic at world zoom.
     *
     * A plain var rather than a StateFlow — it is read once, when the map is built,
     * and never observed. Emitting it would only cause recompositions on every pan.
     */
    var mapCamera: MapCamera? = null

    /** A place the Passport tab wants centred the next time the map shows it; the map consumes it. */
    var mapFocusRequest: String? = null

    /**
     * The passport the camera was last centred for, or null if it never was this process.
     * Like [mapCamera] a plain var: it only gates a one-shot, so tab switches (which rebuild
     * the map) do not re-centre, while a passport change in Settings does.
     */
    var homeCameraFor: String? = null

    private val rawPlaces = MutableStateFlow<List<Place>>(emptyList())

    /**
     * The language place names are shown in. This ViewModel outlives the activity
     * recreation a language change causes, so the names are derived from the raw
     * registry and this locale rather than localized once at load.
     */
    private val _locale = MutableStateFlow(Locale.getDefault())
    fun setLocale(locale: Locale) { _locale.value = locale }

    private val allPlaces: StateFlow<List<Place>> =
        combine(rawPlaces, _locale) { places, locale -> localizePlaces(places, locale) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _englishPassportNames = MutableStateFlow<Map<String, String>>(emptyMap())

    /** The English names, for the picker's search: a German user may still type "Germany". */
    val englishPassportNames: StateFlow<Map<String, String>> = _englishPassportNames

    /**
     * Every passport the pickers can offer, by display name: the localized place name when
     * known, the English one before the localized list has loaded. The one source for the
     * welcome screen, Settings and the import preview.
     */
    val passportNames: StateFlow<Map<String, String>> =
        combine(allPlaces, _englishPassportNames) { places, english ->
            mergeNames(english.keys, places.associate { it.code to it.name }, english)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** The full registry, for surfaces that draw every place rather than a filtered list — the map's labels. */
    val places: StateFlow<List<Place>> = allPlaces

    /**
     * Null until the asset is parsed, and null forever if it cannot be. Every
     * visa surface treats null as "no visa data" and simply does not appear,
     * because a travel map that still works beats a crash on a bad asset.
     */
    private val _visa = MutableStateFlow<VisaRegistry?>(null)

    /**
     * The second passport's registry, null when no second passport is configured
     * or when its asset cannot be loaded. A missing or broken second registry
     * degrades to single-passport behavior rather than taking the screen down.
     */
    private val _secondVisa = MutableStateFlow<VisaRegistry?>(null)

    /** The travel partner's registry; null when no partner passport is set or it cannot load. */
    private val _partnerVisa = MutableStateFlow<VisaRegistry?>(null)

    /** Partner mode is session-level, like [visaLens]: it answers a question about this
     * trip, not a preference, and a stale "on" at the next cold start would make the map
     * quietly show somebody else's constraints. */
    private val _partnerMode = MutableStateFlow(false)
    val partnerMode: StateFlow<Boolean> = _partnerMode

    /** Whether partner mode can be offered: a partner passport with a loaded registry, and
     * the user's own. Nothing to toggle otherwise. */
    val partnerAvailable: StateFlow<Boolean> =
        combine(_visa, _partnerVisa) { visa, partner -> visa != null && partner != null }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** The partner's passport code while their registry is loaded; the map control shows its flag. */
    val partnerPassport: StateFlow<String?> =
        _partnerVisa.map { it?.passport }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The user's own passport code, null until chosen and loaded; the map centres on its country. */
    val homePassport: StateFlow<String?> =
        _visa.map { it?.passport }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * What every visa surface reads. Normally the user's own registries; in partner mode a
     * single registry of the worse answer per place, built by [partnerRegistry], with no
     * second one. Routing the list, the bands, the counts and the filters through this one
     * pair is what keeps them agreeing, the disagreement between surfaces that dual passports otherwise cause.
     */
    private val viewVisas: StateFlow<VisaViews> =
        combine(_visa, _secondVisa, _partnerVisa, _partnerMode) { visa, second, partner, mode ->
            val (v, s) = visaViews(visa, second, partner, mode)
            VisaViews(
                v, s,
                partner.takeIf { mode && visa != null },
                if (mode && visa != null && partner != null) PartnerSources(visa, second, partner) else null,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, VisaViews(null, null, null))

    /** The user's own passports, never the pair: for surfaces partner mode must not reach. */
    private val ownVisas: StateFlow<VisaViews> =
        combine(_visa, _secondVisa) { visa, second -> VisaViews(visa, second, null) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, VisaViews(null, null, null))

    /** The user's own primary registry even in partner mode, where [visa] is the pair. Passport strength ranks this one. */
    val ownVisa: StateFlow<VisaRegistry?> =
        ownVisas.map { it.visa }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val ownSecondVisa: StateFlow<VisaRegistry?> =
        ownVisas.map { it.second }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val visa: StateFlow<VisaRegistry?> =
        viewVisas.map { it.visa }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val secondVisa: StateFlow<VisaRegistry?> =
        viewVisas.map { it.second }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The real registries behind the pair while partner mode is on, for credit and per-row
     * links: [visa] then carries only the user's metadata. Null otherwise. */
    internal val partnerSources: StateFlow<PartnerSources?> =
        viewVisas.map { it.sources }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query

    private val _grouping = MutableStateFlow(Grouping.CONTINENT)
    val grouping: StateFlow<Grouping> = _grouping

    /**
     * Prefixed with the grouping's name (e.g. "CONTINENT:Europe") so the same
     * header string in two groupings does not share a collapsed/expanded state.
     */
    val collapsedHeaders: StateFlow<Set<String>> = settings.collapsedHeaders

    val seenAchievements: StateFlow<Set<String>?> = settings.seenAchievements

    /** The vaccines the user has ticked in Settings; device-only health data, read-only here. */
    val vaccines: StateFlow<Set<VaccineId>> = settings.vaccines
    val unitSystem: StateFlow<com.riedel.beyondborders.settings.UnitSystem> = settings.unitSystem

    fun setSeenAchievements(ids: Set<String>) = settings.setSeenAchievements(ids)

    /** Called by the map and passport screens on every mark. Goes straight to the
     * platform Vibrator rather than Compose's performHapticFeedback, which many
     * phones gate behind a separate, often-off "touch feedback" setting. */
    fun vibrate() {
        if (settings.hapticsEnabled.value) haptics.tap()
    }

    fun toggleHeaderCollapsed(grouping: Grouping, header: String) {
        val key = "${grouping.name}:$header"
        val current = settings.collapsedHeaders.value
        settings.setCollapsedHeaders(
            if (key in current) current - key else current + key
        )
    }

    private val _statusFilter = MutableStateFlow(StatusFilter.ALL)
    val statusFilter: StateFlow<StatusFilter> = _statusFilter

    private val _mode = MutableStateFlow(PassportMode.TRAVEL)
    val mode: StateFlow<PassportMode> = _mode

    private val _visaFilter = MutableStateFlow<VisaFilter>(VisaFilter.All)
    val visaFilter: StateFlow<VisaFilter> = _visaFilter

    /** "My wishlist" toggle on the visa list. Kept beside [visaFilter] rather than inside it
     * so it composes with every category chip; the chip row never offers or drops it. */
    private val _wishlistOnly = MutableStateFlow(false)
    val wishlistOnly: StateFlow<Boolean> = _wishlistOnly

    /** Whether the map paints visa requirements instead of your own history. */
    private val _visaLens = MutableStateFlow(false)
    val visaLens: StateFlow<Boolean> = _visaLens

    /** Whether, and by which grouping, the map paints region completion instead
     * of your own history. Mutually exclusive with [visaLens] — both are ways
     * of temporarily replacing the travel colours, and showing two answers to
     * "what am I looking at" at once would just be confusing. */
    private val _regionMode = MutableStateFlow(RegionMode.OFF)
    val regionMode: StateFlow<RegionMode> = _regionMode

    /**
     * The place being looked at, if any: the map's card and the passport's expanded
     * visa row are two views of this one value rather than two selections. Opening
     * Suriname in the list and switching to the map should land on Suriname.
     */
    private val _selectedCode = MutableStateFlow<String?>(null)
    val selectedCode: StateFlow<String?> = _selectedCode

    /** Code -> status for every place the user has marked. Drives the map colours. */
    val statuses: StateFlow<Map<String, PlaceStatus>> =
        repo.statuses.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /**
     * False until Room has delivered its first statuses. [statuses] starts as an empty map,
     * which is indistinguishable from a user who has marked nothing; Quick add needs the
     * difference to take its "already marked at open" snapshot once, from real data.
     */
    val statusesLoaded: StateFlow<Boolean> =
        repo.statuses.map { true }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val stats: StateFlow<TravelStats> =
        combine(allPlaces, statuses, settings.denominator) { places, statuses, denom -> computeStats(places, statuses, denom) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, TravelStats.EMPTY)

    /** The rows the passport list should render, already filtered and ordered, together with the
     * filters they were built under in one value, so a reader can tell which filters a list reflects
     * (the raw filter flows run ahead of the derived rows). */
    val rowsStamped: StateFlow<StampedRows<PlaceRow>> =
        combine(allPlaces, statuses, _query, _grouping, _statusFilter) { places, st, q, grouping, filter ->
            StampedRows(buildRows(places, st, q, filter, grouping), query = q, statusFilter = filter)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, StampedRows(emptyList()))

    /**
     * Which place codes the map's visa lens should paint in each band, empty while
     * the lens is off. Computed here rather than in the composable so that panning
     * the map does not re-bucket 252 places on every frame.
     */
    val visaBands: StateFlow<Map<VisaBand, Set<String>>> =
        combine(viewVisas, _visaLens) { (visa, secondVisa), lens ->
            bandCodes(visa, secondVisa, lens)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Which place codes the visa lens should paint grey: this passport's dataset
     * has no answer for them at all, an "honest gap" rather than a sixth band. With
     * two passports it is the intersection of their two gaps: grey means neither
     * passport has an answer, so the covered side of that is a union, not an
     * intersection. Reading it the other way round paints most of the map grey. */
    val visaNoData: StateFlow<Set<String>> =
        combine(allPlaces, viewVisas, _visaLens) { places, (visa, secondVisa), lens ->
            noDataCodes(places, visa, secondVisa, lens)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** Which place codes the map's region view should paint in each layer,
     * empty while the mode is off. Computed here for the same reason [visaBands]
     * is: panning the map should not re-bucket every region on every frame. */
    val regionBands: StateFlow<Map<RegionStyleKey, Set<String>>> =
        combine(stats, statuses, _regionMode) { stats, statuses, mode -> regionBandCodes(mode, stats, statuses) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** The rows the visa list should render, already filtered and ordered, stamped with the filters
     * they were built under (see [rowsStamped]). */
    val visaRowsStamped: StateFlow<StampedRows<VisaRow>> =
        combine(
            allPlaces,
            viewVisas,
            statuses,
            combine(_query, _visaFilter, _wishlistOnly) { q, filter, wish -> Triple(q, filter, wish) },
        ) { places, (visa, secondVisa), st, (q, filter, wish) ->
            StampedRows(
                buildVisaRows(places, visa, secondVisa, st, q, filter, wish),
                query = q, visaFilter = filter, wishlistOnly = wish,
            )
        }
            .stateIn(viewModelScope, SharingStarted.Eagerly, StampedRows(emptyList()))

    /** "9 of your 12 wishlist places need no embassy" — the join neither dataset can
     * do alone. Null while there is nothing to say: no visa asset, or no wishlist. */
    val wishlistEasyText: StateFlow<UiText?> =
        // Own passports only, combined like the visa rows: partner mode is a map/list
        // lens, not something the stats card should change its count for.
        combine(allPlaces, statuses, ownVisas, settings.denominator) { places, st, own, denom ->
            computeWishlistEasyText(places, st, own.visa, denom, own.second)
        }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _showReviewPrompt = MutableStateFlow(false)

    /** True while the "rate us" dialog should be up. Shown at most once per ViewModel, i.e.
     * once per cold start, so a dismissed prompt cannot come back on a tab switch. */
    val showReviewPrompt: StateFlow<Boolean> = _showReviewPrompt

    private val _reviewBeenCount = MutableStateFlow(0)

    /** The Been/Lived count the dialog quotes back to the user; set when it is raised. */
    val reviewBeenCount: StateFlow<Int> = _reviewBeenCount

    private val reviewScreenCalm = MutableStateFlow(false)
    private val reviewHolds = MutableStateFlow(0)

    /** Root reports whether the app is in the foreground on a screen where a dialog would
     * not cut across what the user is doing (not Settings). */
    fun setReviewScreenCalm(calm: Boolean) {
        reviewScreenCalm.value = calm
    }

    /** Overlays that mark places without a place sheet (Quick add) hold the prompt back
     * while they are up; every [holdReview] is paired with a [releaseReview]. */
    fun holdReview() = reviewHolds.update { it + 1 }

    fun releaseReview() = reviewHolds.update { it - 1 }

    private val reviewQuiet: StateFlow<Boolean> =
        combine(selectedCode, reviewHolds, reviewScreenCalm) { code, holds, calm -> code == null && holds == 0 && calm }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private var reviewWatching = false
    private var reviewShown = false

    /**
     * Call once the statuses have loaded, from an install the rating prompt is allowed on.
     * The dialog is raised after the user marks a place Been or Lived, not on launch, and
     * only once the app has been quiet for [REVIEW_QUIET_MS]: no further mark, no place
     * sheet or Quick add open, in the foreground and not on Settings. Someone adding countries in a row would just tap it away, so every new
     * mark restarts the wait and a sheet that opens during it restarts it too.
     */
    fun watchForReviewMoment(installedAtMs: Long) {
        if (reviewWatching) return
        reviewWatching = true
        viewModelScope.launch {
            // The first emission is the baseline; only a later rise by exactly one counts as
            // "just marked". Other changes are filtered out before collectLatest so that a
            // drop does not cancel a wait already running, and an import, restore or bulk add
            // (a jump of several) is not mistaken for the user marking a place.
            var previous = -1
            repo.statuses.map { st -> st.values.count { it.isBeen } }.distinctUntilChanged().mapNotNull { count ->
                val markedOne = isSingleMarkRise(previous, count)
                previous = count
                if (markedOne) count else null
            }.collectLatest {
                if (reviewShown) return@collectLatest
                delay(REVIEW_QUIET_MS)
                while (true) {
                    reviewQuiet.first { it }
                    delay(REVIEW_QUIET_MS)
                    if (reviewQuiet.value) break
                }
                // Re-read: the count may have dropped again while we waited.
                val count = repo.statuses.first().values.count { it.isBeen }
                if (reviewPromptEligible(count, installedAtMs, System.currentTimeMillis(), settings.reviewState.value)) {
                    reviewShown = true
                    _reviewBeenCount.value = count
                    _showReviewPrompt.value = true
                }
            }
        }
    }

    /** Hide without recording anything (used when Rate could not open the store). */
    fun hideReviewPrompt() {
        _showReviewPrompt.value = false
    }

    /** Back or tap-outside: not an answer, so it costs no ask, but it snoozes the prompt for
     * the retry period, otherwise an eligible user would meet it on every single start. */
    fun dismissReviewPrompt(nowMs: Long) {
        settings.setReviewState(settings.reviewState.value.copy(lastAskedAtMs = nowMs))
        _showReviewPrompt.value = false
    }

    fun answerReviewPrompt(choice: ReviewChoice, nowMs: Long) {
        settings.setReviewState(reviewStateAfter(settings.reviewState.value, choice, nowMs))
        _showReviewPrompt.value = false
    }

    init {
        viewModelScope.launch { rawPlaces.value = repo.places() }
        viewModelScope.launch {
            _englishPassportNames.value = visaRepo.availablePassports()
                .associateWith { code -> repo.place(code)?.name ?: code }
        }
        viewModelScope.launch {
            // A StateFlow re-emits its current value to a new collector, so this
            // both loads the initial registry and reloads it on every nationality
            // switch from Settings — one path, not an init load plus a separate
            // reactor for later changes.
            // Combined with dataVersion so a finished visa update reloads the registry in
            // the running app. The value is ignored; only its change matters.
            combine(settings.nationality, visaRepo.dataVersion) { nationality, _ -> nationality }.collect { nationality ->
                // No passport chosen — a steady state after "Skip for now" on the
                // welcome screen, not only a transient one. Nothing to load, and no
                // fallback to apply; loading DEFAULT_PASSPORT here would recreate the
                // silent-default bug the welcome screen exists to avoid.
                if (nationality == null) return@collect
                // A malformed or missing asset must not take the travel map down
                // with it, so this is caught rather than allowed to kill the scope.
                // The build script is what stops it happening; this is the seatbelt.
                _visa.value = load(nationality)
                    // A nationality that no longer has an asset is not hypothetical:
                    // the key lives in the backed-up preferences file, so a restore
                    // onto a build with a different asset set brings one along. Before
                    // this fell back, the result was a permanently blank visa tab with
                    // nothing logged to explain it.
                    ?: load(VisaRegistry.DEFAULT_PASSPORT)?.also {
                        settings.setNationality(VisaRegistry.DEFAULT_PASSPORT)
                    }
            }
        }
        viewModelScope.launch {
            combine(settings.secondNationality, visaRepo.dataVersion) { second, _ -> second }.collect { secondNationality ->
                // A broken second passport degrades to single-passport behavior
                // rather than breaking the working primary. Null when no second
                // passport is configured, or when its asset cannot be loaded.
                _secondVisa.value = secondNationality?.let { load(it) }
            }
        }
        viewModelScope.launch {
            // dataVersion: a finished visa update reloads the partner's registry too.
            combine(settings.partnerNationality, settings.nationality, settings.secondNationality, visaRepo.dataVersion) { partner, own, second, _ ->
                effectivePartner(partner, own, second)
            }.collect { partner ->
                _partnerVisa.value = partner?.let { load(it) }
                // Removing the partner (or losing their asset) must not leave the mode on
                // with nothing behind it: the toggle disappears, so nothing could turn it off.
                if (_partnerVisa.value == null) setPartnerMode(false)
            }
        }
        // The categories on offer change whenever any registry behind the view does (the
        // mode flipping, a passport switched in Settings, a partner added), and a selected
        // chip the new list lacks would leave an empty list with nothing to explain it.
        // One collector on the view, so the pair registry is built once per change.
        viewModelScope.launch {
            viewVisas.collect { _visaFilter.value = revalidatedFilter(_visaFilter.value, it) }
        }
        // Without a registry the tab row is not drawn, so a mode left on VISA would strand
        // the user on the "unavailable" page. Only reachable when a reload (a finished visa
        // update) finds neither the passport's asset nor the default readable; the
        // nationality itself is never cleared once set.
        viewModelScope.launch {
            viewVisas.collect { _mode.update { mode -> modeOrTravel(mode, it.visa) } }
        }
    }

    fun setPartnerMode(value: Boolean) {
        if (_partnerMode.value != value) _partnerMode.value = value
    }

    init {
        // New data can drop a category (or a whole chip), and a chip that is no longer
        // offered would leave the list filtered to nothing with no way to see why.
        viewModelScope.launch {
            combine(_visa, _secondVisa) { primary, second -> primary to second }.collect { (primary, second) ->
                if (primary != null) _visaFilter.update { visaFilterStillOffered(it, visaFilters(primary, second)) }
            }
        }
    }

    fun setQuery(value: String) { _query.value = value }
    fun setGrouping(value: Grouping) { _grouping.value = value }
    fun setStatusFilter(value: StatusFilter) { _statusFilter.value = value }
    fun select(code: String?) { _selectedCode.value = code }

    /** Select from a list outside the map: also ask the map to centre on it. */
    fun selectFromList(code: String?) {
        mapFocusRequest = code
        select(code)
    }
    fun setMode(value: PassportMode) { _mode.value = value }

    /**
     * Makes [code] reachable in the Passport list for a "show this country" jump: selects
     * it, picks the mode, and, when the country has a row, drops whatever would hide it
     * (see [showInListPlan]). Returns whether the row exists, so a country with nothing
     * to show leaves the user's query and filters alone.
     */
    fun showInList(code: String, mode: PassportMode): Boolean {
        select(code)
        setMode(mode)
        val place = placeOf(code)
        val grouping = _grouping.value
        val plan = showInListPlan(
            mode = mode,
            present = if (mode == PassportMode.VISA) combinedRequirementOf(code) != null else place != null,
            collapseKey = place?.let { "${grouping.name}:${sectionHeader(it, grouping)}" },
            collapsed = settings.collapsedHeaders.value,
        )
        if (!plan.present) return false
        setQuery("")
        if (plan.resetStatusFilter) setStatusFilter(StatusFilter.ALL)
        if (plan.resetVisaFilters) {
            setVisaFilter(VisaFilter.All)
            setWishlistOnly(false)
        }
        plan.collapseKeyToDrop?.let { settings.setCollapsedHeaders(settings.collapsedHeaders.value - it) }
        return true
    }

    fun setVisaFilter(value: VisaFilter) { _visaFilter.value = value }
    fun setWishlistOnly(value: Boolean) { _wishlistOnly.value = value }

    fun setVisaLens(value: Boolean) {
        _visaLens.value = value
        if (value) _regionMode.value = RegionMode.OFF
    }

    fun setRegionMode(value: RegionMode) {
        _regionMode.value = value
        if (value != RegionMode.OFF) _visaLens.value = false
    }

    /**
     * Load one passport's registry, or null if its asset is missing or unreadable.
     *
     * Logged rather than swallowed: this is the failure that presents as "the visa
     * tab is empty and I don't know why", so the reason belongs somewhere a bug
     * report can reach even though the UI has nothing useful to say about it.
     */
    private suspend fun load(passport: String): VisaRegistry? =
        try {
            visaRepo.registry(passport)
        } catch (e: Exception) {
            Log.w(TAG, "No usable visa data for the selected passport: ${e.javaClass.simpleName}")
            null
        }

    fun placeOf(code: String): Place? = allPlaces.value.firstOrNull { it.code == code }

    fun statusOf(code: String): PlaceStatus = statuses.value[code] ?: PlaceStatus.NONE

    fun requirementOf(code: String): VisaRequirement? = _visa.value?.get(code)

    /**
     * The combined requirement for one place, or null if neither passport has an answer.
     *
     * Returns the less restrictive of the two when both passports have an answer, the
     * single answer when only one does, and null when neither does. Ties go to the
     * primary passport.
     */
    fun combinedRequirementOf(code: String): CombinedRequirement? {
        val own = combineRequirements(_visa.value?.get(code), _secondVisa.value?.get(code))
        // The partner registry comes from the same snapshot the rows are built from, not
        // from the mode flag: a row and its decoration can then only disagree for the
        // moment the downstream list lags the snapshot, never by reading two sources.
        val partner = viewVisas.value.partner ?: return own
        return combineForPartners(own?.winner, partner[code], if (own?.secondWon == true) _secondVisa.value?.passport else null)
    }

    /**
     * Set one place's status. One place: no cascade, ever. If the user asks for
     * the status it already has, clear it — that makes a second tap on "Been" an
     * undo, which is what people expect from a toggle.
     *
     * Deciding which of the two it is belongs to [PlaceRepository.toggleStatus], not
     * here: [statuses] is a frame or two behind the database, which is close enough
     * to paint with and not close enough to compare against.
     */
    fun toggle(code: String, target: PlaceStatus) {
        viewModelScope.launch { repo.toggleStatus(code, target) }
    }

    /** Absolute counterpart of [toggle] for menus: NONE clears. */
    fun setStatus(code: String, status: PlaceStatus) {
        viewModelScope.launch { repo.setStatus(code, status) }
    }

    /** Null until a passport is chosen; the Passport tab prompts for it while null. */
    val nationality: StateFlow<String?> = settings.nationality

    fun setNationality(code: String) = settings.setNationality(code)

    /** The user's own passports that have an expiry date, primary first; empty when none is set. */
    val expiryEntries: StateFlow<List<ExpiryEntry>> =
        combine(
            settings.nationality, settings.secondNationality,
            settings.passportExpiry(PassportSlot.PRIMARY), settings.passportExpiry(PassportSlot.SECOND),
        ) { primary, second, primaryDate, secondDate ->
            listOfNotNull(
                primary?.let { c -> primaryDate?.let { ExpiryEntry(PassportSlot.PRIMARY, c, it) } },
                second?.takeIf { it != primary }?.let { c -> secondDate?.let { ExpiryEntry(PassportSlot.SECOND, c, it) } },
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    companion object {
        private const val TAG = "PlacesViewModel"

        fun factory(
            repo: PlaceRepository,
            visaRepo: VisaRepository,
            settings: SettingsStore,
            haptics: Haptics,
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                    @Suppress("UNCHECKED_CAST")
                    return PlacesViewModel(repo, visaRepo, settings, haptics) as T
                }
            }
    }
}

// --- pure functions, unit-testable without Android ---------------------------

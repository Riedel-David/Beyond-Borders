package com.riedel.beyondborders.ui.places

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.tan
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.riedel.beyondborders.R
import com.riedel.beyondborders.core.Haptics
import com.riedel.beyondborders.data.place.INFORMAL_REGIONS
import com.riedel.beyondborders.data.place.Bounds
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.place.PlaceRepository
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.data.place.foldForSearch
import com.riedel.beyondborders.data.place.foldForSort
import com.riedel.beyondborders.data.place.sortInitial
import com.riedel.beyondborders.data.place.localizePlaces
import com.riedel.beyondborders.data.visa.VisaBand
import com.riedel.beyondborders.data.visa.VisaCategory
import com.riedel.beyondborders.data.visa.VisaConfidence
import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.data.visa.VisaRepository
import com.riedel.beyondborders.data.visa.VisaRequirement
import com.riedel.beyondborders.data.visa.band
import com.riedel.beyondborders.settings.Denominator
import com.riedel.beyondborders.settings.PassportSlot
import com.riedel.beyondborders.settings.ReviewState
import com.riedel.beyondborders.settings.SettingsStore
import com.riedel.beyondborders.settings.VaccineId
import com.riedel.beyondborders.ui.UiText
import com.riedel.beyondborders.ui.settings.ExpiryStatus
import com.riedel.beyondborders.ui.settings.expiryStatus
import com.riedel.beyondborders.ui.settings.worstFirst
import com.riedel.beyondborders.ui.oldestVisaAsOf
import com.riedel.beyondborders.ui.theme.RegionSlots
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

/** How the passport list is ordered. */
enum class Grouping { CONTINENT, REGION, ALPHABETICAL }

/** Off, or which grouping the map's region heatmap should paint by. */
enum class RegionMode { OFF, OFFICIAL, INFORMAL }

/**
 * A region's own completion, bucketed for the map heatmap.
 *
 * Four bands rather than a continuous shade for the same reason the visa lens is
 * four bands and not a gradient: MapLibre bakes a layer's colour in at style-build
 * time, so painting has to be "one pre-built layer per discrete value plus a
 * setFilter", and that only stays cheap if the number of values stays small and
 * fixed regardless of how many regions exist.
 */
enum class RegionBand { NONE, SOME, MOST, DONE }

/** One pre-built heatmap layer: a hue slot (which region) at a band (how done). */
data class RegionStyleKey(val slot: Int, val band: RegionBand)

/** Off -> Informal -> Official -> Off, one tap at a time: the named groupings people
 * think in come first, the UN's list one tap later. */
fun nextRegionMode(mode: RegionMode): RegionMode = when (mode) {
    RegionMode.OFF -> RegionMode.INFORMAL
    RegionMode.INFORMAL -> RegionMode.OFFICIAL
    RegionMode.OFFICIAL -> RegionMode.OFF
}

/**
 * Which rows the passport list shows.
 *
 * [BEEN] is the superset — visited *and* lived, matching what the stats card counts
 * — and [LIVED] narrows to the handful inside it. A "Been" filter that hid the
 * places you have lived in would contradict the number at the top of the screen.
 */
enum class StatusFilter(val text: UiText) {
    ALL(UiText.Res(R.string.places_filter_all)),
    BEEN(UiText.Res(R.string.places_filter_been)),
    LIVED(UiText.Res(R.string.places_filter_lived)),
    WISHLIST(UiText.Res(R.string.places_filter_want)),
    NONE(UiText.Res(R.string.places_filter_none)),
}

/**
 * Which question the passport tab is answering.
 *
 * One screen with two modes rather than a fifth tab: both are the same 252 rows
 * with the same search field, and the interesting move — "I have been to 40
 * places; where else can I go without paperwork?" — is a mode switch away rather
 * than a navigation.
 */
enum class PassportMode(val text: UiText) {
    TRAVEL(UiText.Res(R.string.places_mode_travel)),
    VISA(UiText.Res(R.string.places_mode_visa)),
}

/**
 * Which requirement the visa list shows.
 *
 * [EASY] is the useful default view of a passport: everything that needs no
 * embassy appointment, which is [VisaCategory.VISA_FREE], [VisaCategory.ETA] and
 * [VisaCategory.VISA_ON_ARRIVAL] together. [Category] narrows to exactly one.
 */
sealed interface VisaFilter {
    val text: UiText

    data object All : VisaFilter {
        override val text = UiText.Res(R.string.places_visa_filter_all)
    }

    data object Easy : VisaFilter {
        override val text = UiText.Res(R.string.places_visa_filter_easy)
    }

    /** Visa-free with a stay of 90 days or more — long enough to actually live somewhere. */
    data object LongStay : VisaFilter {
        override val text = UiText.Res(R.string.places_visa_filter_long_stay)
    }

    data class Category(val category: VisaCategory) : VisaFilter {
        override val text get() = UiText.Res(category.labelRes)
    }
}

data class PlaceRow(val place: Place, val status: PlaceStatus)

/**
 * One row of the visa list: the place, what it wants, and whether you have been —
 * because "visa-free and I've never been" is the row worth acting on.
 */
data class VisaRow(
    val place: Place,
    val requirement: VisaRequirement,
    val status: PlaceStatus,
)

/** [been] counts visited and lived together; see [PlaceStatus.isBeen]. [codes] is
 * every member place, for the "where have I been / still need to go" detail popup —
 * default empty so the many existing call sites that only care about the count
 * did not need to change. */
data class ContinentStat(val continent: String, val been: Int, val total: Int, val codes: Set<String> = emptySet())

/** Same shape as [ContinentStat], one per UN M49 region ("Northern Europe",
 * "Western Africa") rather than per continent. */
data class RegionStat(val region: String, val been: Int, val total: Int, val codes: Set<String> = emptySet())

/** One of [INFORMAL_REGIONS] — "Balkans", "Benelux" — with how many of its member
 * codes are been vs. how many exist in this build's 252, after the denominator. */
data class NamedGroupStat(val name: String, val been: Int, val total: Int, val codes: Set<String> = emptySet())

data class TravelStats(
    /** Strictly [PlaceStatus.VISITED]; for the map legend, which has a dot per colour. */
    val visited: Int,
    val lived: Int,
    val wishlist: Int,
    val total: Int,
    val continents: List<ContinentStat>,
    val regions: List<RegionStat> = emptyList(),
    val informalRegions: List<NamedGroupStat> = emptyList(),
    /** "11% of the world's land area, 47% of its population" — null while
     * nothing is marked. See [worldCoverageText]. */
    val coverageText: UiText? = null,
) {
    /** Places you have set foot in. The headline number, and never smaller than [visited]. */
    val been: Int = visited + lived

    val percent: Int = if (total == 0) 0 else (been * 100) / total

    /** Continents with at least one visit — the "6 of 8 continents" headline. */
    val continentsTouched: Int = continents.count { it.been > 0 }

    /** "2 places from finishing Europe" — null once every continent is either
     * untouched or already finished. See [almostFinishedNudgeText]. */
    val nudgeText: UiText? = almostFinishedNudgeText(continents)

    companion object {
        val EMPTY = TravelStats(0, 0, 0, 0, emptyList())
    }
}

/**
 * Where the map was last looking.
 *
 * Plain numbers rather than MapLibre's `CameraPosition`: this file is host-tested,
 * and the ViewModel has no other reason to know which map SDK draws the thing.
 */
data class MapCamera(val latitude: Double, val longitude: Double, val zoom: Double)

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

    /** Which place codes the map's region heatmap should paint in each band,
     * empty while the mode is off. Computed here for the same reason [visaBands]
     * is: panning the map should not re-bucket every region on every frame. */
    val regionBands: StateFlow<Map<RegionStyleKey, Set<String>>> =
        combine(stats, _regionMode) { stats, mode -> regionBandCodes(mode, stats) }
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
            Log.w(TAG, "No usable visa data for passport $passport", e)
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

/**
 * "2 places from finishing Europe" — the continent closest to done that is not
 * already done, ties broken alphabetically so the message is stable. Null if
 * every continent is either untouched or already finished, since there is
 * nothing left to nudge towards.
 */
internal fun almostFinishedNudgeText(continents: List<ContinentStat>): UiText? {
    val candidate = continents
        .filter { it.been > 0 && it.been < it.total }
        .minWithOrNull(compareBy({ it.total - it.been }, { it.continent }))
        ?: return null
    val remaining = candidate.total - candidate.been
    return UiText.Plural(R.plurals.places_nudge, remaining, remaining, geoNameText(candidate.continent))
}

/**
 * "Oceania — 2 of 25" — the continent furthest from done, for the stats screen's
 * "Least covered" line. Ties broken by the smaller [ContinentStat.been], then by
 * name, so the result never flickers between two continents with the same ratio.
 * Null with nothing marked at all (every continent 0/total says nothing worth a
 * line) and null once every continent is finished (nothing left to point at).
 */
internal fun leastCoveredContinentText(continents: List<ContinentStat>): UiText? {
    if (continents.all { it.been == 0 }) return null
    val worst = continents
        .filter { it.total > 0 && it.been < it.total }
        .minWithOrNull(compareBy(
            { it.been.toDouble() / it.total },
            { it.been },
            { it.continent },
        ))
        ?: return null
    return UiText.Res(R.string.places_least_covered, geoNameText(worst.continent), worst.been, worst.total)
}

/**
 * "9 of your 12 wishlist places need no embassy" — the one line neither the
 * travel history nor the visa asset can say alone. Null with nothing to join:
 * no visa data, no wishlist, or a wishlist with nothing easy in it.
 *
 * Follows the chosen [denominator] like [computeStats] does, so this line's "of your N
 * wishlist places" agrees with the wishlist count on the stats card above it.
 */
internal fun computeWishlistEasyText(
    places: List<Place>,
    statuses: Map<String, PlaceStatus>,
    visa: VisaRegistry?,
    denominator: Denominator = Denominator.ALL,
    secondVisa: VisaRegistry? = null,
): UiText? {
    if (visa == null) return null
    val countedCodes = places.filter(denominator::includes).map { it.code }.toSet()
    val wishlistCodes = statuses.filter { it.value == PlaceStatus.WISHLIST && it.key in countedCodes }.keys
    if (wishlistCodes.isEmpty()) return null
    val easy = wishlistCodes.count { code ->
        combineRequirements(visa[code], secondVisa?.get(code))?.winner?.isEasy == true
    }
    if (easy == 0) return null
    val wishlist = wishlistCodes.size
    return UiText.Plural(R.plurals.places_wishlist_easy, wishlist, easy, wishlist)
}

/** Whether [place] counts towards the chosen [Denominator]. */
internal fun Denominator.includes(place: Place): Boolean = when (this) {
    Denominator.ALL -> true
    Denominator.UN_MEMBER -> place.unMember
    Denominator.INHABITED -> !place.uninhabited
}

internal fun computeStats(
    places: List<Place>,
    statuses: Map<String, PlaceStatus>,
    denominator: Denominator = Denominator.ALL,
): TravelStats {
    // Filtered once, up front: the denominator changes what counts as "been" too,
    // not only the total, so a place marked outside the chosen set (e.g. a
    // dependency, while counting only UN members) contributes to neither side of
    // the fraction rather than inflating "been" past a shrunken "total".
    val counted = places.filter(denominator::includes)
    val countedCodes = counted.map { it.code }.toSet()

    val continents = counted
        .groupBy { it.continent }
        .map { (continent, group) ->
            ContinentStat(
                continent = continent,
                been = group.count { statuses[it.code]?.isBeen == true },
                total = group.size,
                codes = group.map { it.code }.toSet(),
            )
        }
        // Biggest achievement first, then alphabetically so the order is stable.
        .sortedWith(compareByDescending<ContinentStat> { it.been }.thenBy { it.continent })

    val regions = counted
        .groupBy { it.region }
        .map { (region, group) ->
            RegionStat(
                region = region,
                been = group.count { statuses[it.code]?.isBeen == true },
                total = group.size,
                codes = group.map { it.code }.toSet(),
            )
        }
        .sortedWith(compareByDescending<RegionStat> { it.been }.thenBy { it.region })

    val countedStatuses = statuses.filterKeys { it in countedCodes }

    return TravelStats(
        visited = countedStatuses.count { it.value == PlaceStatus.VISITED },
        lived = countedStatuses.count { it.value == PlaceStatus.LIVED },
        wishlist = countedStatuses.count { it.value == PlaceStatus.WISHLIST },
        total = counted.size,
        continents = continents,
        regions = regions,
        informalRegions = computeInformalRegionStats(countedCodes, statuses),
        coverageText = worldCoverageText(counted, statuses),
    )
}

/**
 * Membership, not a grouping: a place belongs to zero or one of [INFORMAL_REGIONS],
 * unlike continent/region, which partition every place. [countedCodes] is already
 * the denominator-filtered set, so a group's `total` shrinks the same way a
 * continent's does when e.g. only UN members are counted.
 */
internal fun computeInformalRegionStats(
    countedCodes: Set<String>,
    statuses: Map<String, PlaceStatus>,
): List<NamedGroupStat> = INFORMAL_REGIONS
    .map { group ->
        val codes = group.codes intersect countedCodes
        NamedGroupStat(
            name = group.name,
            been = codes.count { statuses[it]?.isBeen == true },
            total = codes.size,
            codes = codes,
        )
    }
    .sortedWith(compareByDescending<NamedGroupStat> { it.been }.thenBy { it.name })

/**
 * "11% of the world's land area, 47% of its population" — a number 40 of 252
 * cannot say, because it distinguishes Russia from Monaco. Built entirely from
 * fields the asset already carries (see `tools/geo/build_geo.py`), so this
 * needs no new asset field or download, only the join. Null until at least one
 * place with area or population behind it has been marked.
 *
 * Callers pass the denominator-filtered places (see [computeStats]), so the share is
 * of the chosen set: with UN members only, Greenland's area is in neither side.
 */
internal fun worldCoverageText(places: List<Place>, statuses: Map<String, PlaceStatus>): UiText? {
    val totalArea = places.sumOf { it.areaKm2 }
    val totalPop = places.sumOf { it.popEst }
    if (totalArea == 0L || totalPop == 0L) return null
    val been = places.filter { statuses[it.code]?.isBeen == true }
    val beenArea = been.sumOf { it.areaKm2 }
    val beenPop = been.sumOf { it.popEst }
    if (beenArea == 0L && beenPop == 0L) return null
    return UiText.Res(R.string.places_coverage, (beenArea * 100 / totalArea).toInt(), (beenPop * 100 / totalPop).toInt())
}

/**
 * Bucket every requirement into its map band.
 *
 * Returns an empty map when the lens is off or the asset failed to load, which the
 * map reads as "paint nothing" — so a missing visa.json costs the lens and nothing
 * else. When two passports are configured, uses the combined (less restrictive)
 * requirement.
 */
internal fun bandCodes(
    visa: VisaRegistry?,
    secondVisa: VisaRegistry?,
    lens: Boolean,
): Map<VisaBand, Set<String>> {
    if (visa == null || !lens) return emptyMap()

    // All codes that at least one registry covers
    val allCodes = (visa.requirements.map { it.code } + (secondVisa?.requirements?.map { it.code } ?: emptyList())).toSet()

    return allCodes
        .mapNotNull { code ->
            val combined = combineRequirements(visa[code], secondVisa?.get(code))
            combined?.let { code to it.winner.category.band }
        }
        .groupBy({ it.second }, { it.first })
        .mapValues { (_, codes) -> codes.toSet() }
}

/** The better answer per place across both passports, as the list and the map show it. */
private fun combinedWinners(visa: VisaRegistry?, secondVisa: VisaRegistry?): List<VisaRequirement> {
    if (visa == null) return emptyList()
    val codes = visa.requirements.map { it.code } + (secondVisa?.requirements?.map { it.code } ?: emptyList())
    return codes.toSet().mapNotNull { combineRequirements(visa[it], secondVisa?.get(it))?.winner }
}

/** How many places have each category once the two passports are combined. */
internal fun combinedCategoryCounts(
    visa: VisaRegistry?,
    secondVisa: VisaRegistry?,
): Map<VisaCategory, Int> =
    combinedWinners(visa, secondVisa).groupingBy { it.category }.eachCount()

/** The headline numbers of the combined result: places answered, visa-free, and easy. */
internal data class CombinedTotals(val answered: Int, val visaFree: Int, val easy: Int)

internal fun combinedTotals(visa: VisaRegistry?, secondVisa: VisaRegistry?): CombinedTotals {
    val winners = combinedWinners(visa, secondVisa)
    return CombinedTotals(winners.size, winners.count { it.isVisaFree }, winners.count { it.isEasy })
}

/**
 * How many places the map paints in each band, from the same combined result as
 * [bandCodes]. The legends and the summary bar read this rather than one registry's
 * own counts, so with two passports a band the map draws always has a legend entry
 * and the numbers add up to what is painted.
 */
internal fun combinedBandCounts(
    visa: VisaRegistry?,
    secondVisa: VisaRegistry?,
): Map<VisaBand, Int> =
    bandCodes(visa, secondVisa, lens = true).mapValues { it.value.size }

/**
 * Every place this passport's [VisaRegistry] has no requirement for at all.
 *
 * DE's dataset covers all 252 places, so this is always empty for it; every other
 * passport is generic-tier and only has real answers where a specific programme
 * rule applies. Returns empty when the lens is
 * off or the asset failed to load, the same as [bandCodes]. When two passports are
 * configured, this becomes places where neither passport has an answer — the
 * complement of the union of the two covered sets.
 */
internal fun noDataCodes(
    places: List<Place>,
    visa: VisaRegistry?,
    secondVisa: VisaRegistry?,
    lens: Boolean,
): Set<String> {
    if (visa == null || !lens) return emptySet()
    return places.mapNotNullTo(mutableSetOf()) { it.code.takeUnless { code -> hasVisaAnswer(code, visa, secondVisa) } }
}

/** Whether at least one passport has an answer for [code]: the union that [noDataCodes] and the map card share. */
internal fun hasVisaAnswer(code: String, visa: VisaRegistry?, secondVisa: VisaRegistry?): Boolean =
    visa?.get(code) != null || secondVisa?.get(code) != null

/** The honest-gap case for one place, for surfaces that must not depend on the lens: a registry is loaded and neither passport answers. */
internal fun lacksVisaAnswer(code: String, visa: VisaRegistry?, secondVisa: VisaRegistry?): Boolean =
    visa != null && !hasVisaAnswer(code, visa, secondVisa)

/**
 * Bucket every region (or, in [RegionMode.INFORMAL], every named grouping) by its
 * hue slot ([RegionSlots]) and completion band, so the map can paint each region in
 * its own colour at a strength that says how done it is.
 *
 * Returns an empty map when the mode is off, which the map reads the same way it
 * reads an empty visa-band map: paint nothing.
 *
 * Informal groupings overlap (Scandinavia sits inside the Nordics), but a place can
 * only be painted once. The grouping listed first in [INFORMAL_REGIONS] claims it,
 * so Norway, Sweden and Denmark show as Scandinavia and the Nordics layer keeps
 * only Finland and Iceland. The order is the list's, not the stats' (those are
 * re-sorted by progress), so a place does not change colour as you travel.
 */
internal fun regionBandCodes(mode: RegionMode, stats: TravelStats): Map<RegionStyleKey, Set<String>> {
    val buckets = when (mode) {
        RegionMode.OFF -> return emptyMap()
        RegionMode.OFFICIAL -> stats.regions.map {
            Triple(RegionSlots.forOfficial(it.region), Pair(it.been, it.total), it.codes)
        }
        RegionMode.INFORMAL -> stats.informalRegions
            .sortedBy { s -> INFORMAL_REGIONS.indexOfFirst { it.name == s.name }.let { if (it < 0) Int.MAX_VALUE else it } }
            .map { Triple(RegionSlots.forInformal(it.name), Pair(it.been, it.total), it.codes) }
    }
    val result = mutableMapOf<RegionStyleKey, MutableSet<String>>()
    val claimed = mutableSetOf<String>()
    buckets.forEach { (slot, progress, codes) ->
        val (been, total) = progress
        if (total == 0) return@forEach
        val band = when {
            been == 0 -> RegionBand.NONE
            been == total -> RegionBand.DONE
            been * 2 >= total -> RegionBand.MOST
            else -> RegionBand.SOME
        }
        val mine = codes.filter { claimed.add(it) }
        if (mine.isNotEmpty()) result.getOrPut(RegionStyleKey(slot, band)) { mutableSetOf() }.addAll(mine)
    }
    return result
}

/**
 * The chips the visa list offers, left to right.
 *
 * [VisaFilter.All] and [VisaFilter.Easy] always, then one chip per category the
 * bundled asset actually uses. Offering a category with nothing in it would be a
 * filter that can only ever empty the list, and the count of empty ones changes with
 * the dataset rather than with the build.
 *
 * [VisaCategory.HOME] is left out on purpose: it is one place, it is the passport's
 * own country, and the user knows they can go home.
 */
internal fun visaFilters(visa: VisaRegistry?, secondVisa: VisaRegistry? = null): List<VisaFilter> {
    if (visa == null) return emptyList()
    // From the combined result the list itself shows, so with two passports every
    // category in the list has a chip and no chip is empty.
    val counts = combinedCategoryCounts(visa, secondVisa)
    return buildList {
        add(VisaFilter.All)
        add(VisaFilter.Easy)
        add(VisaFilter.LongStay)
        VisaCategory.entries.forEach { category ->
            if (category == VisaCategory.HOME) return@forEach
            if ((counts[category] ?: 0) > 0) add(VisaFilter.Category(category))
        }
    }
}

/** [current] if the chip row still offers it, otherwise back to [VisaFilter.All]. */
internal fun visaFilterStillOffered(current: VisaFilter, offered: List<VisaFilter>): VisaFilter =
    if (current in offered) current else VisaFilter.All

/**
 * The visa list, filtered and ordered.
 *
 * Ordered by requirement first and name second, so the answer to "where can I go"
 * is the top of the list rather than something to scroll for. [VisaCategory]'s own
 * declaration order is the ramp — easiest first — so `ordinal` is the sort key on
 * purpose rather than by accident.
 *
 * Uninhabited places sort last within their category for the same reason they do
 * in the travel list: Bouvet Island should never be above Spain. When two passports
 * are configured, uses the combined (less restrictive) requirement.
 */
internal fun buildVisaRows(
    places: List<Place>,
    visa: VisaRegistry?,
    secondVisa: VisaRegistry?,
    statuses: Map<String, PlaceStatus>,
    query: String,
    filter: VisaFilter,
    wishlistOnly: Boolean = false,
): List<VisaRow> {
    if (visa == null) return emptyList()
    val needle = query.trim().foldForSearch()
    return places.asSequence()
        .filter { needle.isEmpty() || it.searchKey.contains(needle) }
        // A place with no requirement is dropped rather than shown blank. The
        // build script guarantees there are none; this keeps the list honest if a
        // future asset disagrees with a future registry. When two passports are
        // configured, a place with no answer from either is also dropped.
        .mapNotNull { place ->
            combineRequirements(visa[place.code], secondVisa?.get(place.code))?.let { combined ->
                VisaRow(place, combined.winner, statuses[place.code] ?: PlaceStatus.NONE)
            }
        }
        // Composes with the chip: "My wishlist" + "No embassy" is the easy wishlist places.
        .filter { !wishlistOnly || it.status == PlaceStatus.WISHLIST }
        .filter {
            when (filter) {
                VisaFilter.All -> true
                VisaFilter.Easy -> it.requirement.isEasy
                VisaFilter.LongStay ->
                    it.requirement.category == VisaCategory.VISA_FREE && (it.requirement.days ?: 0) >= 90
                is VisaFilter.Category -> it.requirement.category == filter.category
            }
        }
        .sortedWith(
            compareBy(
                { it.requirement.category.ordinal },
                { it.place.uninhabited },
                { it.place.sortKey },
            )
        )
        .toList()
}

internal fun buildRows(
    places: List<Place>,
    statuses: Map<String, PlaceStatus>,
    query: String,
    filter: StatusFilter,
    grouping: Grouping,
): List<PlaceRow> {
    val needle = query.trim().foldForSearch()
    val matching = places.asSequence()
        .filter { needle.isEmpty() || it.searchKey.contains(needle) }
        .map { PlaceRow(it, statuses[it.code] ?: PlaceStatus.NONE) }
        .filter {
            when (filter) {
                StatusFilter.ALL -> true
                StatusFilter.BEEN -> it.status.isBeen
                StatusFilter.LIVED -> it.status == PlaceStatus.LIVED
                StatusFilter.WISHLIST -> it.status == PlaceStatus.WISHLIST
                StatusFilter.NONE -> it.status == PlaceStatus.NONE
            }
        }

    // Uninhabited places (Bouvet Island, Heard Island) always sort last: they are
    // real places and stay selectable, but they should never be in the way of
    // finding Spain.
    val comparator: Comparator<PlaceRow> = when (grouping) {
        Grouping.CONTINENT -> compareBy({ it.place.continent }, { it.place.uninhabited }, { it.place.sortKey })
        Grouping.REGION -> compareBy({ it.place.region }, { it.place.uninhabited }, { it.place.sortKey })
        Grouping.ALPHABETICAL -> compareBy({ it.place.uninhabited }, { it.place.sortKey })
    }
    return matching.sortedWith(comparator).toList()
}

/** The one header the uninhabited block sits under; see [sectionHeader]. */
internal const val UNINHABITED_HEADER = "Uninhabited"

/**
 * Which section header a row belongs under.
 *
 * Two things here are not obvious. Letters come off [Place.sortKey], so a place is
 * filed under the same letter the sort just ordered it by — Åland Islands under A
 * rather than under its own Å at the bottom of the list.
 *
 * And the uninhabited places get one header of their own instead of a second run of
 * letters. They sort last as a block, and all seven of them start with a letter some
 * inhabited place already used, so per-letter headers there repeated the alphabet at
 * the foot of the list *and* gave the LazyColumn two items with the same key — which
 * throws ("Key header-S was used multiple times") the moment a filter or a search
 * brings both runs on screen together, as searching "south" in A-Z order did.
 *
 * Continent and region grouping need neither: the uninhabited places sort last inside
 * their own continent or region, so every header stays one contiguous run.
 */
internal fun sectionHeader(place: Place, grouping: Grouping): String = when (grouping) {
    Grouping.CONTINENT -> place.continent
    Grouping.REGION -> place.region
    Grouping.ALPHABETICAL ->
        if (place.uninhabited) UNINHABITED_HEADER else sortInitial(place.sortKey)
}

/**
 * The result of combining two passport's visa requirements for one place.
 *
 * [winner] is the complete requirement from whichever passport won — never a
 * synthesized one, so curated fields stay intact. [fromPrimary] distinguishes
 * ties and single-sided answers so the UI can attribute correctly.
 */
data class CombinedRequirement(
    val winner: VisaRequirement,
    val fromPrimary: Boolean,
    /** Set only by partner mode: both people's answers and who limits the pair. */
    val partner: PartnerComparison? = null,
) {
    /**
     * Whether a dual-passport comparison was won by the second passport, the only case
     * that needs attributing to it. Always false in partner mode, where [fromPrimary]
     * only says whose answer limits the pair and there is no second passport to credit.
     */
    val secondWon: Boolean get() = partner == null && !fromPrimary
}

/** What the visa surfaces read: the registries to show, and the partner's when partner mode is in force. */
internal data class VisaViews(
    val visa: VisaRegistry?,
    val second: VisaRegistry?,
    val partner: VisaRegistry?,
    val sources: PartnerSources? = null,
)

/** The three real registries behind a partner-mode view, which all need crediting. */
internal data class PartnerSources(val you: VisaRegistry, val second: VisaRegistry?, val partner: VisaRegistry) {
    val all: List<VisaRegistry> get() = listOfNotNull(you, second, partner)
    val own: List<VisaRegistry> get() = listOfNotNull(you, second)
}

/** The registry a row's links and credit come from: the partner's where their answer limits the pair. */
internal fun rowSource(visa: VisaRegistry, sources: PartnerSources?, comparison: PartnerComparison?): VisaRegistry =
    if (sources != null && comparison?.blocker == PartnerBlocker.PARTNER) sources.partner else visa

/** [mode], or [PassportMode.TRAVEL] when there is no registry for the Visa tab to show. */
internal fun modeOrTravel(mode: PassportMode, visa: VisaRegistry?): PassportMode =
    if (visa == null) PassportMode.TRAVEL else mode

/** The chip to keep after the registries behind [views] changed: the selected one if still offered, else All. */
internal fun revalidatedFilter(selected: VisaFilter, views: VisaViews): VisaFilter =
    filterOrAll(selected, visaFilters(views.visa, views.second))

/** The selected chip if the new list still offers it, otherwise back to All. */
internal fun filterOrAll(selected: VisaFilter, offered: List<VisaFilter>): VisaFilter =
    if (selected in offered) selected else VisaFilter.All

/** Which of the two travellers' passports sets the pair's answer. */
enum class PartnerBlocker { YOU, PARTNER, NEITHER }

/** Both answers behind a partner-mode result, so the sheet can show "You" and "Partner". */
data class PartnerComparison(
    val you: VisaRequirement,
    val partner: VisaRequirement,
    val blocker: PartnerBlocker,
    /** The user's passport that gave their side, when it is their second one ("via FR"). */
    val youVia: String? = null,
)

/**
 * Combine two passports' requirements for one place, choosing the less restrictive.
 *
 * The rule is comparison on [VisaCategory.ordinal] (documented as load-bearing, lower
 * is better), so the traveller is shown the best path either passport offers: HOME,
 * VISA_FREE, ETA, VISA_ON_ARRIVAL, E_VISA, VISA_REQUIRED, CHECK, PERMIT_REQUIRED,
 * NO_ADMISSION. A definite visa path therefore beats the other passport's unknown
 * CHECK, and CHECK beats a definite permit or refusal, which is the same order
 * buildVisaRows sorts by. Returns the whole winning requirement — never a synthesized one — so
 * curated fields (`note`, `confidence`, `sourceUrl`, `origin`, `datasetSaid`,
 * `officialUrl`, `officialFor`) all belong to the passport whose answer won.
 *
 * Ties on category go to the primary passport, so a user whose two passports agree
 * sees text identical to today's single-passport experience, unless both state a
 * number of days and the second allows strictly more: the longer stay is the less
 * restrictive answer. A missing [VisaRequirement.days] is not read as zero, so it
 * never loses a tie on its own. One side missing a
 * requirement means the side that has one wins.
 */
internal fun combineRequirements(
    primary: VisaRequirement?,
    second: VisaRequirement?,
): CombinedRequirement? {
    if (primary == null && second == null) return null
    if (primary == null) return CombinedRequirement(second!!, fromPrimary = false)
    if (second == null) return CombinedRequirement(primary, fromPrimary = true)

    // Lower ordinal wins; on equal categories the longer stated stay wins, and
    // anything still tied goes to primary.
    val winner = when {
        primary.category.ordinal != second.category.ordinal ->
            if (primary.category.ordinal < second.category.ordinal) primary else second
        primary.days != null && second.days != null && second.days > primary.days -> second
        else -> primary
    }
    return CombinedRequirement(winner, fromPrimary = winner === primary)
}

/**
 * Combine the user's answer and the travel partner's for one place: the pair is only as
 * easy as the harder of the two, the opposite of [combineRequirements].
 *
 * "Harder" is the higher [VisaCategory.ordinal], which already puts a definite permit or
 * refusal above an unknown ([VisaCategory.CHECK]), and CHECK above every easier answer: a
 * definite "no" must not be hidden behind "unknown", while CHECK still stops the pair
 * claiming a certainty the data lacks. When the categories tie, the stricter stay is
 * shown, as the stay the pair can count on; a stated limit is stricter than none, and only
 * two unstated or two equal limits are a tie, which goes to [you]. The winning requirement
 * is returned whole so its note and source belong to the passport that sets the answer,
 * except that LOW confidence on either side is carried onto the result. [youVia] names
 * the user's second passport when it gave their side, for the "via" wording.
 *
 * Null when either side has no answer: one person's unknown cannot make a place "easy
 * for both", and the map draws that as no data.
 */
internal fun combineForPartners(
    you: VisaRequirement?,
    partner: VisaRequirement?,
    youVia: String? = null,
): CombinedRequirement? {
    if (you == null || partner == null) return null
    // Precedence is the category order itself: a definite permit or refusal outranks an
    // unknown (CHECK), which outranks any easier definite answer. Within a category the
    // stricter stay decides.
    val blocker = when {
        you.category.ordinal != partner.category.ordinal ->
            if (you.category.ordinal > partner.category.ordinal) PartnerBlocker.YOU else PartnerBlocker.PARTNER
        else -> stricterStay(you.days, partner.days)
    }
    var winner = if (blocker == PartnerBlocker.PARTNER) partner else you
    // A shaky answer on either side must not be laundered by the other side's solid one.
    if ((you.confidence == VisaConfidence.LOW || partner.confidence == VisaConfidence.LOW) &&
        winner.confidence != VisaConfidence.LOW
    ) winner = winner.copy(confidence = VisaConfidence.LOW)
    return CombinedRequirement(
        winner,
        fromPrimary = blocker != PartnerBlocker.PARTNER,
        PartnerComparison(you, partner, blocker, youVia),
    )
}

/** The partner passport to use: none if it is one of the user's own, which is no partner at all. */
internal fun effectivePartner(partner: String?, own: String?, second: String?): String? =
    partner?.takeIf { it != own && it != second }

/** Who the shorter stay belongs to: a stated limit beats an unstated one, equal (or both unstated) is neither. */
private fun stricterStay(you: Int?, partner: Int?): PartnerBlocker = when {
    you == partner -> PartnerBlocker.NEITHER
    you == null -> PartnerBlocker.PARTNER
    partner == null -> PartnerBlocker.YOU
    you < partner -> PartnerBlocker.YOU
    else -> PartnerBlocker.PARTNER
}

/**
 * One registry holding, per place, the pair's answer from [combineForPartners]. The user's
 * side is their own best-of ([combineRequirements] over [visa] and [second]) computed
 * first, so a dual national is judged on the passport that serves them best. Places either
 * side has no answer for are absent, which the map reads as no data. Dated by the oldest
 * of the datasets involved, the only honest date for a mixture.
 */
internal fun partnerRegistry(visa: VisaRegistry, second: VisaRegistry?, partner: VisaRegistry): VisaRegistry {
    val codes = visa.requirements.map { it.code } + (second?.requirements?.map { it.code } ?: emptyList())
    val answers = codes.toSet().mapNotNull { code ->
        combineForPartners(combineRequirements(visa[code], second?.get(code))?.winner, partner[code])?.winner
    }
    val asOf = oldestVisaAsOf(listOfNotNull(visa.asOf, second?.asOf, partner.asOf))
    return visa.withRequirements(answers, asOf)
}

/** The registries the visa surfaces should read: the user's own, or in partner mode the pair's. */
internal fun visaViews(
    visa: VisaRegistry?,
    second: VisaRegistry?,
    partner: VisaRegistry?,
    partnerMode: Boolean,
): Pair<VisaRegistry?, VisaRegistry?> =
    if (partnerMode && visa != null && partner != null) partnerRegistry(visa, second, partner) to null
    else visa to second

/** A code's display name: the localized one wins, the English one covers the moment before
 * the localized list loads, the code itself is the last resort. */
internal fun localizedName(code: String, localized: Map<String, String>, english: Map<String, String>): String =
    localized[code] ?: english[code] ?: code

internal fun mergeNames(
    codes: Iterable<String>,
    localized: Map<String, String>,
    english: Map<String, String>,
): Map<String, String> = codes.associateWith { localizedName(it, localized, english) }

/**
 * Continent and region sections are keyed and sorted by their English name, which is the
 * wrong order once the headers read in another language (Ostafrika after Melanesien). This
 * re-orders whole sections by the folded display label; [rows] keep their order inside a
 * section (the sort is stable) and A-Z grouping, whose headers are letters, is untouched.
 */
internal fun sortSectionsByLabel(rows: List<PlaceRow>, grouping: Grouping, label: (String) -> String): List<PlaceRow> {
    if (grouping == Grouping.ALPHABETICAL) return rows
    val folded = HashMap<String, String>()
    return rows.sortedBy { row ->
        val key = sectionHeader(row.place, grouping)
        folded.getOrPut(key) { label(key).foldForSort() }
    }
}

/**
 * Sovereign-by-data places that search does not widen to: Northern Cyprus and Somaliland are
 * not recognised states, so Quick add leaves them to the map and the Passport list. One that
 * was already marked still appears through `alsoShow`, so it can be reviewed or unticked.
 */
internal val QUICK_ADD_SEARCH_SKIP: Set<String> = setOf("XN", "XS")

/**
 * The 15 states that clear roughly 29 million international arrivals a year (UN Tourism
 * basis, 2024/2025, read off regional tables, so approximate). Quick add opens on these
 * only: the dialog is a fast way to tick the obvious ones, and the rest of the world is
 * meant to be found through the Passport list or the map. The cut below 15 is blurry
 * (Poland, Croatia, Hungary, Czechia sit nearby and were not confirmed), which is why
 * the list stops where the evidence is firm. Hong Kong and Macau are territories, not
 * states, and are not here.
 */
internal val QUICK_ADD_TOP_CODES: Set<String> = setOf(
    "FR", "ES", "IT", "TR", "US", "MX", "CN", "JP", "GB", "DE", "GR", "AT", "TH", "PT", "SA",
)

/**
 * The rows Quick add lists, continent by continent, filtered by [query] with the same
 * folding the Passport search uses. With an empty query that is [QUICK_ADD_TOP_CODES]
 * plus [alsoShow], the places the user had already marked when the dialog opened, so a
 * Peru ticked last week is still there to review or untick. The caller fixes [alsoShow]
 * at open: reading live statuses would make a row jump or vanish under the finger.
 * Once the user types, it widens to every sovereign state — the UN members plus the
 * places that are their own sovereign (Taiwan, Kosovo...), a place whose
 * [Place.englishSovereign] is itself, which leaves out dependencies such as Greenland,
 * and the curated [QUICK_ADD_SEARCH_SKIP] pair (a skipped place already in [alsoShow] stays) —
 * so searching for "Peru" finds it instead of an empty list that looks broken. Statuses
 * are deliberately not an input: the order depends on the places and the query only, so
 * a tick does not re-sort the list. Each row reads its status when it is drawn; the
 * [PlaceRow.status] here is a placeholder.
 */
internal fun quickAddRows(
    places: List<Place>,
    query: String,
    alsoShow: Set<String> = emptySet(),
): List<PlaceRow> =
    buildRows(
        places.filter {
            val sovereign = it.unMember || it.englishSovereign == it.englishName
            // The same needle buildRows uses: a query that folds to nothing (a lone combining
            // mark) must not widen the set while buildRows treats it as no search at all.
            val widenedTo = query.trim().foldForSearch().isNotEmpty() && it.code !in QUICK_ADD_SEARCH_SKIP
            sovereign && (widenedTo || it.code in QUICK_ADD_TOP_CODES || it.code in alsoShow)
        },
        emptyMap(),
        query,
        StatusFilter.ALL,
        Grouping.CONTINENT,
    )

/** [rows] under their continent key, in the order given — one section per continent. */
internal fun quickAddSections(rows: List<PlaceRow>): List<Pair<String, List<PlaceRow>>> =
    rows.groupBy { it.place.continent }.toList()

/**
 * Lived is a stronger answer than "Been", so Quick add leaves it alone: the row shows
 * the status and is inert, since toggling it would downgrade or erase it on a stray
 * tap in a fast list. Want is not locked: Want to Been is the commonest transition
 * there is, so ticking it writes Been (and unticking returns it to unmarked, which
 * does drop the wish). Lived is changed from the Passport list or the map.
 */
internal fun isQuickAddLocked(status: PlaceStatus): Boolean = status == PlaceStatus.LIVED

/** What a tap on a row writes: null when the row is locked, otherwise Been or clear. */
internal fun quickAddTarget(current: PlaceStatus): PlaceStatus? = when {
    isQuickAddLocked(current) -> null
    current == PlaceStatus.VISITED -> PlaceStatus.NONE
    else -> PlaceStatus.VISITED
}

/** Whether the checkbox shows ticked: Lived counts as been, Want does not. */
internal fun quickAddChecked(status: PlaceStatus): Boolean = status.isBeen

internal const val REVIEW_MIN_BEEN = 5
internal const val REVIEW_MIN_INSTALL_DAYS = 7
internal const val REVIEW_MAX_ASKS = 2
internal const val REVIEW_RETRY_DAYS = 30
internal const val REVIEW_QUIET_MS = 12_000L
private const val DAY_MS = 24L * 60 * 60 * 1000

/** The Been count went up by exactly one since the previous emission (-1 = none seen yet). */
internal fun isSingleMarkRise(previous: Int, count: Int): Boolean = previous >= 0 && count == previous + 1

enum class ReviewChoice { RATE, LATER, NEVER }

/** The rating prompt points at Google Play, so it is only for installs from the Play Store
 * (or any debug build, which is how it gets looked at). Sideloaded and F-Droid installs
 * report another installer, or none. */
internal fun reviewChannelAllowed(installer: String?, isDebug: Boolean): Boolean =
    isDebug || installer == "com.android.vending"

/** Whether the "rate us" dialog may appear on this cold start; every condition must hold. */
internal fun reviewPromptEligible(beenCount: Int, installedAtMs: Long, nowMs: Long, state: ReviewState): Boolean =
    beenCount >= REVIEW_MIN_BEEN &&
        nowMs - installedAtMs >= REVIEW_MIN_INSTALL_DAYS * DAY_MS &&
        !state.done &&
        state.asksCount < REVIEW_MAX_ASKS &&
        (state.lastAskedAtMs == 0L || state.lastAskedAtMs > nowMs || nowMs - state.lastAskedAtMs >= REVIEW_RETRY_DAYS * DAY_MS)

/** The state after an answer. A "Later" on the last allowed ask counts as "never". */
internal fun reviewStateAfter(state: ReviewState, choice: ReviewChoice, nowMs: Long): ReviewState {
    val asks = state.asksCount + 1
    return ReviewState(
        asksCount = asks,
        lastAskedAtMs = nowMs,
        done = choice != ReviewChoice.LATER || asks >= REVIEW_MAX_ASKS,
    )
}

/**
 * The "slightly zoomed" camera on a home country. MapLibre zoom 0 shows the world 512 dp wide, so
 * the zoom at which the box spans about a quarter of a [widthDp] wide map is
 * log2(widthDp / 4 * 360 / (512 * span)); 400 dp is the phone this was tuned on.
 * The centre is the middle of the box in Mercator y, not the mean latitude, so a tall country
 * far from the equator (Norway, Chile) is not drawn off-centre.
 * Latitude counts 1.5 times because Mercator stretches it. Clamped so a small country is not a
 * tight fit and a huge one (Russia) falls back to nearly the world view. A box with west > east
 * crosses the antimeridian, so its longitude span wraps instead of going negative.
 */
internal fun homeCamera(bounds: Bounds, widthDp: Double = HOME_REFERENCE_WIDTH_DP): MapCamera {
    val rawLon = bounds.east - bounds.west
    val lonSpan = if (rawLon < 0) rawLon + 360.0 else rawLon
    val latSpan = bounds.north - bounds.south
    var lon = bounds.west + lonSpan / 2
    if (lon > 180.0) lon -= 360.0
    val lat = mercatorToLatitude((latitudeToMercator(bounds.north) + latitudeToMercator(bounds.south)) / 2)
    val span = maxOf(lonSpan, latSpan * 1.5)
    val zoom = if (span <= 0.0 || widthDp <= 0.0) HOME_ZOOM_MAX else ln(widthDp / 4.0 * 360.0 / (512.0 * span)) / ln(2.0)
    return MapCamera(lat, lon, zoom.coerceIn(HOME_ZOOM_MIN, HOME_ZOOM_MAX))
}

private const val HOME_ZOOM_MIN = 1.0
private const val HOME_ZOOM_MAX = 3.0
internal const val HOME_REFERENCE_WIDTH_DP = 400.0

private const val MERCATOR_MAX_LAT = 85.0511287798

/** Web-Mercator y of a latitude, in radians; the latitude is clamped to the projection's limit. */
/** The map centres only on a selection somebody asked it to show, never on one it already has in view. */
internal fun shouldFlyToSelection(request: String?, selected: String?, mapReady: Boolean, regionActive: Boolean): Boolean =
    mapReady && !regionActive && selected != null && request == selected

internal fun latitudeToMercator(lat: Double): Double =
    ln(tan(PI / 4 + Math.toRadians(lat.coerceIn(-MERCATOR_MAX_LAT, MERCATOR_MAX_LAT)) / 2))

/** The latitude, in degrees, at a Web-Mercator y given in radians. */
internal fun mercatorToLatitude(y: Double): Double =
    Math.toDegrees(2 * atan(exp(y)) - PI / 2)

/**
 * Whether the map should glide to the home country now. Yes when the passport differs from the
 * one last centred for (a change in Settings), or on the first run if the user has not moved the
 * map yet. "Not moved" is a saved camera that is absent or still near the world view (zoom below
 * 1), not an exact match for the starting camera: MapLibre may report that one a hair off.
 */
internal fun shouldCentreOnHome(centredFor: String?, code: String, saved: MapCamera?): Boolean = when {
    centredFor == code -> false
    centredFor != null -> true
    else -> saved == null || saved.zoom < HOME_ZOOM_MIN
}

/**
 * A derived row list with the filters it was built under. The fields a list does not use
 * keep their defaults, which the settle check for the other mode ignores.
 */
data class StampedRows<T>(
    val rows: List<T>,
    val query: String = "",
    val statusFilter: StatusFilter = StatusFilter.ALL,
    val visaFilter: VisaFilter = VisaFilter.All,
    val wishlistOnly: Boolean = false,
)

/** What [PlacesViewModel.showInList] changes to make a country's row reachable. */
internal data class ShowInListPlan(
    val present: Boolean,
    val resetStatusFilter: Boolean,
    val resetVisaFilters: Boolean,
    val collapseKeyToDrop: String?,
)

/**
 * Nothing is reset for a country with no row to show ([present] false): wiping the user's
 * filters for a jump that cannot land helps no one. The collapse key is dropped only in
 * the travel list, the only one with collapsible sections, and only if it is collapsed.
 */
internal fun showInListPlan(
    mode: PassportMode,
    present: Boolean,
    collapseKey: String?,
    collapsed: Set<String>,
): ShowInListPlan = when {
    !present -> ShowInListPlan(false, false, false, null)
    mode == PassportMode.VISA -> ShowInListPlan(true, false, true, null)
    else -> ShowInListPlan(true, true, false, collapseKey?.takeIf { it in collapsed })
}

/** One block of the map's selected-country card; the list [countryCardSections] returns is its order, top to bottom. */
internal enum class SheetSectionId { VISA, ADVISORY, STATUS, VACCINES, WEATHER, EMERGENCY, PLUGS, MONEY, BASICS, HOLIDAYS, FOOTER }

/**
 * Which blocks of the map's selected-country card are on screen, in order. Collapsed, the card is
 * what it always was: the visa answer under the visa lens, the status chips otherwise. Expanded
 * into the sheet it carries everything about the country whichever lens is on: the user's own
 * status chips first, then the visa answer, then the advisory. A new block is one more id here
 * and one more branch where the sheet renders the list. The advisory is left out for the user's
 * own country, where advice about going home is not for them. [info] is the data-driven
 * blocks this place has (see [SheetInfo.sections]); a place without data for one simply lacks it.
 * The expanded sheet ends in one footer for every source line, which draws nothing if it has none.
 */
internal fun countryCardSections(
    lens: Boolean,
    expanded: Boolean,
    advisoryApplies: Boolean,
    info: List<SheetSectionId> = emptyList(),
): List<SheetSectionId> = buildList {
    if (expanded || !lens) add(SheetSectionId.STATUS)
    if (expanded || lens) add(SheetSectionId.VISA)
    if (expanded && advisoryApplies) add(SheetSectionId.ADVISORY)
    if (expanded) {
        addAll(info)
        add(SheetSectionId.FOOTER)
    }
}

/** Fraction of the screen height the card may take: more when expanded, the old cap when not. */
internal fun cardMaxHeightFraction(expanded: Boolean): Float = if (expanded) 0.8f else 0.6f

/** The sheet's openness (0 collapsed, 1 expanded) after the finger moved [dyPx] down; the travel is the card's full range in px. */
internal fun sheetFractionAfterDrag(fraction: Float, dyPx: Float, travelPx: Float): Float =
    (fraction - dyPx / travelPx.coerceAtLeast(1f)).coerceIn(0f, 1f)

/** The distance one full open is spread over: the measured height difference once reported, else [fallbackPx], never under [minPx]. */
internal fun sheetTravelPx(measuredPx: Float, fallbackPx: Float, minPx: Float): Float =
    (if (measuredPx > 0f) measuredPx else fallbackPx).coerceAtLeast(minPx)

/** Release speed (px/s) at which a flick decides the direction regardless of where the card is. */
internal const val SHEET_FLING_PX_PER_SEC = 700f

/** Where the sheet settles on release: a flick wins, otherwise the nearer end. [velocityPxPerSec] is positive downward. */
internal fun sheetSettleExpanded(fraction: Float, velocityPxPerSec: Float): Boolean = when {
    velocityPxPerSec <= -SHEET_FLING_PX_PER_SEC -> true
    velocityPxPerSec >= SHEET_FLING_PX_PER_SEC -> false
    else -> fraction >= 0.5f
}

/** Share of the collapsed card's height a downward drag must pass to dismiss it on release. */
internal const val SHEET_DISMISS_FRACTION = 0.3f

/** How far a collapsed card sits pulled down after the finger moved [dy] (down positive); only ever collapsed, never above rest. */
internal fun sheetDismissOffsetAfterDrag(fraction: Float, offsetPx: Float, dy: Float): Float =
    if (fraction > 0f) offsetPx else (offsetPx + dy).coerceAtLeast(0f)

/** Whether releasing a collapsed card pulled down by [offsetPx] dismisses it: past [thresholdPx], or a downward flick of any length. */
internal fun sheetDismissOnRelease(fraction: Float, offsetPx: Float, velocityPxPerSec: Float, thresholdPx: Float): Boolean =
    fraction == 0f && offsetPx > 0f && (offsetPx >= thresholdPx || velocityPxPerSec >= SHEET_FLING_PX_PER_SEC)

/**
 * The sheet's openness after the nested-scroll connection saw [dy] pixels of drag, or [fraction]
 * unchanged when it takes none. Only a finger counts ([userInput]): a fling is for settling. In
 * the pre-scroll phase the card moves first while it is not fully open (upward) or part-way
 * (downward, so a reversal mid-drag shrinks it before the body scrolls). In the post phase it
 * takes the downward overshoot left when an expanded body is already at its top.
 */
internal fun sheetNestedFraction(fraction: Float, dy: Float, userInput: Boolean, pre: Boolean, travelPx: Float): Float {
    if (!userInput || dy == 0f) return fraction
    val takes = if (pre) (dy < 0f && fraction < 1f) || (dy > 0f && fraction > 0f && fraction < 1f)
    else dy > 0f && fraction > 0f
    return if (takes) sheetFractionAfterDrag(fraction, dy, travelPx) else fraction
}

/**
 * Opacity of the collapsed or expanded body. The expanded text starts to show as soon as the
 * finger moves and is solid by a quarter of the travel, and on the way back it stays solid until the
 * card is nearly small, so the card is never empty mid-drag. The collapsed body cross-fades in
 * the same first quarter, so the total opacity never drops below one.
 */
internal fun sheetBodyAlpha(fraction: Float, expandedBody: Boolean): Float =
    if (expandedBody) (fraction / 0.25f).coerceIn(0f, 1f)
    else ((0.25f - fraction) / 0.25f).coerceIn(0f, 1f)

/** One own passport with an expiry date set. */
data class ExpiryEntry(val slot: PassportSlot, val code: String, val date: java.time.LocalDate)

/** A passport that needs the Passport tab's banner, with how urgent it is. */
data class ExpiryAlert(val entry: ExpiryEntry, val status: ExpiryStatus)

/** Entries that are WATCH or RENEW as of [today], most urgent first; empty (no banner) when all are fine. */
internal fun expiryAlerts(entries: List<ExpiryEntry>, today: java.time.LocalDate): List<ExpiryAlert> =
    worstFirst(entries.map { ExpiryAlert(it, expiryStatus(it.date, today)) }) { it.status }
        .filter { it.status != ExpiryStatus.GOOD }

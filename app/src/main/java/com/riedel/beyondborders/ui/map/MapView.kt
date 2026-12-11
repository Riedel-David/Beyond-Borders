package com.riedel.beyondborders.ui.map

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.PointF
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.riedel.beyondborders.R
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.riedel.beyondborders.data.place.Bounds
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.data.place.foldForSearch
import com.riedel.beyondborders.data.visa.VisaBand
import com.riedel.beyondborders.ui.asString
import com.riedel.beyondborders.ui.places.MapCamera
import com.riedel.beyondborders.ui.places.RegionMode
import com.riedel.beyondborders.ui.places.RegionStyleKey
import com.riedel.beyondborders.ui.places.TravelStats
import com.riedel.beyondborders.ui.places.geoNameText
import com.riedel.beyondborders.ui.theme.MapPalette
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer

/**
 * Where the camera sits on a cold start.
 *
 * Zoom 0 is MapLibre's floor and puts the world at 512 dp across, which is wider
 * than a phone — so the far edges of the Pacific are still off-screen and the
 * empty strips above Greenland and below Antarctica are painted by the ocean
 * background layer, which is why they look like sea rather than like a bug.
 */
private val WORLD = CameraPosition.Builder()
    .target(LatLng(18.0, 10.0))
    .zoom(0.0)
    .build()

private fun MapCamera.toCameraPosition(): CameraPosition = CameraPosition.Builder()
    .target(LatLng(latitude, longitude))
    .zoom(zoom)
    .build()

/**
 * How forgiving a tap is, in dp. Tapping Monaco or Singapore at world zoom means
 * hitting a two-pixel shape, so a miss falls back to a square of this radius
 * around the finger.
 */
private const val TAP_SLOP_DP = 16f

/** Which region/grouping a tapped place belongs to, in the mode that was active. */
internal data class RegionTapInfo(
    val place: Place,
    val name: String,
    val been: Int,
    val total: Int,
    val codes: Set<String>,
)

internal fun regionInfoFor(
    code: String,
    mode: RegionMode,
    stats: TravelStats,
    placeOf: (String) -> Place?,
): RegionTapInfo? {
    val place = placeOf(code) ?: return null
    return when (mode) {
        RegionMode.OFF -> null
        RegionMode.OFFICIAL -> stats.regions.firstOrNull { code in it.codes }
            ?.let { RegionTapInfo(place, it.region, it.been, it.total, it.codes) }
        RegionMode.INFORMAL -> stats.informalRegions.firstOrNull { code in it.codes }
            ?.let { RegionTapInfo(place, it.name, it.been, it.total, it.codes) }
    }
}

private const val SNAPSHOT_SETTLE_MS = 1200L

private const val SNAPSHOT_GIVE_UP_MS = 4000L

/**
 * Holds the live [MapLibreMap] and [Style] so Compose can push state into a view
 * that finishes loading long after the first composition.
 *
 * Every mutation is a no-op until the style is ready, and everything is re-applied
 * in [onStyleLoaded]; that keeps the ordering problem out of the composables.
 */
internal class PlacesMapController {
    private var map: MapLibreMap? = null
    private var mapView: MapView? = null
    private var snapshotPending = false
    // The wish list filter was put back by a snapshot, and no frame has shown it yet.
    private var lastRestoreAt: Long? = null
    private var lastSnapshotEndAt: Long? = null
    private var cancelSnapshot: (() -> Unit)? = null
    val snapshotBusy: Boolean get() = snapshotPending
    private var style: Style? = null

    private var appliedVisited: Set<String> = emptySet()
    private var appliedLived: Set<String> = emptySet()
    private var appliedWishlist: Set<String> = emptySet()
    private var lastEffective: Map<String, PlaceStatus>? = null
    private var appliedMarkedForLabels: Set<String> = emptySet()
    private var appliedBands: Map<VisaBand, Set<String>> = emptyMap()
    private var appliedNoData: Set<String> = emptySet()
    private var appliedRegionBands: Map<RegionStyleKey, Set<String>> = emptyMap()
    private var appliedSelection: String? = null
    private var appliedLens = false
    private var appliedRegionActive = false
    private var appliedRegionOutline: Set<String> = emptySet()
    private var appliedLabelNames: Map<String, String> = emptyMap()
    private var appliedPlaces: List<Place>? = null

    /**
     * Labels come from the bundled English GeoJSON; a different language is a
     * layout-property swap on the one label layer, not a style rebuild.
     */
    fun applyLabels(places: List<Place>) {
        val style = style ?: return
        if (places === appliedPlaces) return
        appliedPlaces = places
        val names = places.filter { it.name != it.englishName }.associate { it.code to it.name }
        if (names == appliedLabelNames) return
        appliedLabelNames = names
        // Both layers: a marked country's label lives on the on-marked layer, which would
        // otherwise keep the English name.
        val textField = PropertyFactory.textField(PlacesMapStyle.labelText(names))
        style.getLayerAs<SymbolLayer>(PlacesMapStyle.LAYER_LABELS)?.setProperties(textField)
        style.getLayerAs<SymbolLayer>(PlacesMapStyle.LAYER_LABELS_ON_MARKED)?.setProperties(textField)
    }

    /** Compose state, so an effect waiting for the map to exist re-runs when it does. */
    var mapReady by mutableStateOf(false)
        private set

    fun animateTo(camera: MapCamera) {
        map?.animateCamera(CameraUpdateFactory.newCameraPosition(camera.toCameraPosition()), 600)
    }

    fun attach(map: MapLibreMap, view: MapView) {
        this.map = map
        this.mapView = view
        mapReady = true
        // A new style is about to load (first load or a palette change); until it
        // lands, the old one belongs to layers the map is discarding.
        style = null
    }

    fun onStyleLoaded(style: Style) {
        this.style = style
        // Force a re-apply: this style object has fresh layers with empty filters.
        appliedVisited = emptySet()
        appliedLived = emptySet()
        appliedWishlist = emptySet()
        lastEffective = null
        appliedMarkedForLabels = emptySet()
        appliedBands = emptyMap()
        appliedNoData = emptySet()
        appliedRegionBands = emptyMap()
        appliedSelection = null
        appliedLens = false
        appliedRegionOutline = emptySet()
        appliedRegionActive = false
        appliedLabelNames = emptyMap()
        appliedPlaces = null
    }

    fun detach() {
        map = null
        // Ends a pending snapshot now: its posted callbacks must not touch the map
        // that is being destroyed, and the busy flag must not outlive it.
        cancelSnapshot?.invoke()
        mapView = null
        mapReady = false
        style = null
    }

    /**
     * While [lens] or [regionActive] is on the travel colours are cleared rather
     * than merely covered — a place the asset has no answer for would otherwise
     * show its travel colour under a visa legend, and "I have been here" reading
     * as a visa band is the one thing this map must never say. [applyVisa]'s own
     * grey no-data layer is what actually covers those places once cleared. The
     * region heatmap has the same property for any place outside every named
     * grouping.
     */
    fun applyStatuses(statuses: Map<String, PlaceStatus>, lens: Boolean, regionActive: Boolean) {
        val style = style ?: return
        val effective = if (lens || regionActive) emptyMap() else statuses
        // update{} runs every recomposition; skip the three filterValues passes
        // when nothing they read has changed.
        if (effective === lastEffective || effective == lastEffective) return
        lastEffective = effective
        val visited = effective.filterValues { it == PlaceStatus.VISITED }.keys
        val lived = effective.filterValues { it == PlaceStatus.LIVED }.keys
        val wishlist = effective.filterValues { it == PlaceStatus.WISHLIST }.keys
        if (visited != appliedVisited) {
            style.getLayerAs<FillLayer>(PlacesMapStyle.LAYER_VISITED)
                ?.setFilter(PlacesMapStyle.onlyPlaces(visited))
            appliedVisited = visited.toSet()
        }
        if (lived != appliedLived) {
            style.getLayerAs<FillLayer>(PlacesMapStyle.LAYER_LIVED)
                ?.setFilter(PlacesMapStyle.onlyPlaces(lived))
            appliedLived = lived.toSet()
        }
        if (wishlist != appliedWishlist) {
            style.getLayerAs<FillLayer>(PlacesMapStyle.LAYER_WISHLIST)
                ?.setFilter(PlacesMapStyle.onlyPlaces(wishlist))
            appliedWishlist = wishlist.toSet()
        }

        // Update label layers: in dark mode, labels on marked places use dark text.
        // LAYER_LABELS_ON_MARKED shows only marked codes; LAYER_LABELS shows the rest.
        val marked = visited + lived + wishlist
        if (marked != appliedMarkedForLabels) {
            appliedMarkedForLabels = marked.toSet()
            // Marked labels: show only these codes, respecting zoom.
            val markedFilter = if (marked.isEmpty()) {
                PlacesMapStyle.noPlaces()
            } else {
                Expression.all(
                    Expression.gte(Expression.zoom(), Expression.get("minLabelZoom")),
                    PlacesMapStyle.onlyPlaces(marked)
                )
            }
            style.getLayerAs<SymbolLayer>(PlacesMapStyle.LAYER_LABELS_ON_MARKED)
                ?.setFilter(markedFilter)

            // Unmarked labels: show everything except marked codes, respecting zoom.
            val unmarkedFilter = if (marked.isEmpty()) {
                Expression.gte(Expression.zoom(), Expression.get("minLabelZoom"))
            } else {
                Expression.all(
                    Expression.gte(Expression.zoom(), Expression.get("minLabelZoom")),
                    Expression.not(PlacesMapStyle.onlyPlaces(marked))
                )
            }
            style.getLayerAs<SymbolLayer>(PlacesMapStyle.LAYER_LABELS)
                ?.setFilter(unmarkedFilter)
        }
    }

    /**
     * Which codes each visa band paints, plus [noData]: places this passport's
     * dataset has no answer for, painted grey instead of falling through to
     * unmarked land. Empty means the lens is off.
     */
    fun applyVisa(bands: Map<VisaBand, Set<String>>, noData: Set<String>) {
        val style = style ?: return
        if (bands != appliedBands) {
            appliedBands = bands
            VisaBand.entries.forEach { band ->
                style.getLayerAs<FillLayer>(PlacesMapStyle.visaLayerId(band))
                    ?.setFilter(PlacesMapStyle.onlyPlaces(bands[band].orEmpty()))
            }
        }
        if (noData != appliedNoData) {
            appliedNoData = noData
            style.getLayerAs<FillLayer>(PlacesMapStyle.LAYER_VISA_NO_DATA)
                ?.setFilter(PlacesMapStyle.onlyPlaces(noData))
        }
    }

    /** Which codes each (slot, band) layer paints. Empty map means the heatmap is off. */
    fun applyRegion(bands: Map<RegionStyleKey, Set<String>>) {
        val style = style ?: return
        if (bands == appliedRegionBands) return
        // A key that vanished from [bands] is in the changed set and gets an empty filter.
        val changed = changedRegionKeys(appliedRegionBands, bands)
        appliedRegionBands = bands
        for (key in changed) {
            style.getLayerAs<FillLayer>(PlacesMapStyle.regionLayerId(key.slot, key.band))
                ?.setFilter(PlacesMapStyle.onlyPlaces(bands[key].orEmpty()))
        }
    }

    fun applySelection(code: String?, lens: Boolean, regionActive: Boolean, regionOutline: Set<String>) {
        val style = style ?: return
        if (code == appliedSelection && lens == appliedLens && regionActive == appliedRegionActive &&
            regionOutline == appliedRegionOutline
        ) return
        appliedSelection = code
        appliedLens = lens
        appliedRegionActive = regionActive
        appliedRegionOutline = regionOutline
        val outline =
            if (code == null) PlacesMapStyle.noPlaces() else PlacesMapStyle.onlyPlace(code)
        // Exactly one of the three outlines is armed, so no two of the travel,
        // visa and region views can ever draw over each other.
        val travelFilter = if (lens || regionActive) PlacesMapStyle.noPlaces() else outline
        val visaFilter = if (lens) outline else PlacesMapStyle.noPlaces()
        style.getLayerAs<LineLayer>(PlacesMapStyle.LAYER_SELECTED_CASING)?.setFilter(travelFilter)
        style.getLayerAs<LineLayer>(PlacesMapStyle.LAYER_SELECTED)?.setFilter(travelFilter)
        style.getLayerAs<LineLayer>(PlacesMapStyle.LAYER_VISA_SELECTED_CASING)?.setFilter(visaFilter)
        style.getLayerAs<LineLayer>(PlacesMapStyle.LAYER_VISA_SELECTED)?.setFilter(visaFilter)
        val regionFilter =
            if (regionActive) PlacesMapStyle.onlyPlaces(regionOutline) else PlacesMapStyle.noPlaces()
        style.getLayerAs<LineLayer>(PlacesMapStyle.LAYER_REGION_SELECTED_CASING)?.setFilter(regionFilter)
        style.getLayerAs<LineLayer>(PlacesMapStyle.LAYER_REGION_SELECTED)?.setFilter(regionFilter)
    }

    /** Where the camera goes when search picks a place — its own bounding box,
     * padded so the outline is not flush against the screen edge. */
    fun flyTo(bounds: Bounds) {
        val latLngBounds = LatLngBounds.from(bounds.north, bounds.east, bounds.south, bounds.west)
        map?.animateCamera(CameraUpdateFactory.newLatLngBounds(latLngBounds, 80), 500)
    }

    /**
     * Hit-test a tap, precise first and forgiving second.
     *
     * Queries the label layer alongside the fill: a long country name can
     * overflow past its own polygon (small country, long name), so a tap that
     * lands on the label glyphs rather than the shape must still resolve.
     * Both layers key on the same `code` property, so it doesn't matter which
     * one supplied the hit.
     */
    fun placeCodeAt(point: PointF, slopPx: Float): String? {
        val map = map ?: return null
        val exact = map.queryRenderedFeatures(point, PlacesMapStyle.LAYER_FILL, PlacesMapStyle.LAYER_LABELS, PlacesMapStyle.LAYER_LABELS_ON_MARKED)
        val hit = exact.firstOrNull()
            ?: map.queryRenderedFeatures(
                RectF(
                    point.x - slopPx,
                    point.y - slopPx,
                    point.x + slopPx,
                    point.y + slopPx,
                ),
                PlacesMapStyle.LAYER_FILL,
                PlacesMapStyle.LAYER_LABELS,
                PlacesMapStyle.LAYER_LABELS_ON_MARKED,
            ).firstOrNull()
        return hit?.getStringProperty("code")
    }

    fun screenLocationOf(latLng: LatLng): PointF? = map?.projection?.toScreenLocation(latLng)

    /**
     * The rendered frame, exactly as the user is currently looking at it.
     *
     * Returns false without calling [onReady] if the map hasn't attached yet — a
     * snapshot taken then would never call back at all, rather than fail visibly.
     * A single null-check here (instead of a separate isReady() the caller checks
     * first) closes the gap where the map could detach between the check and the
     * call.
     */
    fun snapshot(hideWishlist: Boolean = false, onDone: (android.graphics.Bitmap?) -> Unit): Boolean {
        val map = map ?: return false
        // One at a time: a second request while the wish list is hidden would capture
        // (or restore) against the first one's state.
        if (snapshotPending) return false
        snapshotPending = true
        val handler = Handler(Looper.getMainLooper())
        // The share card's "Show wishlist countries" switch: the wish list fill layer is
        // emptied for the snapshot and always put back in [finish], whichever way it ends.
        val layer = if (hideWishlist && appliedWishlist.isNotEmpty()) {
            style?.getLayerAs<FillLayer>(PlacesMapStyle.LAYER_WISHLIST)
        } else {
            null
        }
        // A snapshot straight after a restore would still capture the hidden state, so it
        // waits for a rendered frame too, whatever it asks for itself.
        val startedAt = SystemClock.uptimeMillis()
        val needsWait = snapshotNeedsWait(layer != null, lastRestoreAt?.let { startedAt - it })
        val framesRequired = snapshotFramesRequired(lastSnapshotEndAt?.let { startedAt - it })
        var finished = false
        val cleanups = mutableListOf<() -> Unit>()
        fun finish(bitmap: android.graphics.Bitmap?) {
            if (finished) return
            finished = true
            handler.removeCallbacksAndMessages(null)
            cancelSnapshot = null
            cleanups.forEach { runCatching(it) }
            // Not on a map that has been detached since: its style may be gone.
            if (this.map === map && layer != null) {
                layer.setFilter(PlacesMapStyle.onlyPlaces(appliedWishlist))
                lastRestoreAt = SystemClock.uptimeMillis()
            }
            snapshotPending = false
            if (bitmap != null) lastSnapshotEndAt = SystemClock.uptimeMillis()
            onDone(bitmap)
        }
        fun capture() {
            if (finished) return
            runCatching { map.snapshot { bitmap -> finish(bitmap) } }.onFailure { finish(null) }
        }
        cancelSnapshot = { finish(null) }
        // Never leave the layer hidden: if the snapshot callback does not come, give up.
        handler.postDelayed({ finish(null) }, SNAPSHOT_GIVE_UP_MS)
        val view = mapView
        if (!needsWait || view == null) {
            capture()
            return true
        }
        layer?.setFilter(PlacesMapStyle.noPlaces())
        // setFilter only schedules the change: the fill is re-built on a worker thread
        // and a snapshot taken at once still shows the old colour. Wait for a frame that
        // started after the change and then for idle, with a timeout as the fallback.
        val gate = SnapshotGate(framesRequired)
        val willStart = MapView.OnWillStartRenderingFrameListener { gate.onFrameStart() }
        val idle = MapView.OnDidBecomeIdleListener { if (gate.onIdle()) capture() }
        view.addOnWillStartRenderingFrameListener(willStart)
        view.addOnDidBecomeIdleListener(idle)
        cleanups.add {
            view.removeOnWillStartRenderingFrameListener(willStart)
            view.removeOnDidBecomeIdleListener(idle)
        }
        handler.postDelayed({ if (gate.onTimeout()) capture() }, SNAPSHOT_SETTLE_MS)
        return true
    }
}

@Composable
internal fun PlacesMapView(
    controller: PlacesMapController,
    palette: MapPalette,
    statuses: Map<String, PlaceStatus>,
    visaBands: Map<VisaBand, Set<String>>,
    visaNoData: Set<String>,
    lens: Boolean,
    regionBands: Map<RegionStyleKey, Set<String>>,
    regionActive: Boolean,
    selectedCode: String?,
    regionOutline: Set<String>,
    places: List<Place>,
    onTap: (String?) -> Unit,
    initialCamera: MapCamera?,
    onCameraIdle: (MapCamera) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val slopPx = with(LocalDensity.current) { TAP_SLOP_DP.dp.toPx() }

    // Style loading is asynchronous and can finish well after this composition —
    // long enough, on a cold start, for the real statuses to have already arrived
    // from Room. Read through rememberUpdatedState so the style-loaded callback
    // below paints whatever is current *when it fires*, not a stale snapshot from
    // whenever the effect was scheduled, which was painting the map blank until
    // some unrelated recomposition came along to correct it.
    val currentStatuses by rememberUpdatedState(statuses)
    val currentVisaBands by rememberUpdatedState(visaBands)
    val currentVisaNoData by rememberUpdatedState(visaNoData)
    val currentLens by rememberUpdatedState(lens)
    val currentRegionBands by rememberUpdatedState(regionBands)
    val currentRegionActive by rememberUpdatedState(regionActive)
    val currentSelectedCode by rememberUpdatedState(selectedCode)
    val currentRegionOutline by rememberUpdatedState(regionOutline)
    val currentPlaces by rememberUpdatedState(places)
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnCameraIdle by rememberUpdatedState(onCameraIdle)

    val mapView = remember {
        // Must run before any MapView is constructed. No style URL and no
        // WellKnownTileServer: there is no tile server in this app.
        MapLibre.getInstance(context)
        MapView(
            context,
            MapLibreMapOptions.createFromAttributes(context)
                .camera(initialCamera?.toCameraPosition() ?: WORLD)
                .minZoomPreference(0.0)
                .maxZoomPreference(9.0)
                // A flat political map gains nothing from pitch or bearing, and
                // both make it easy to lose your place with a stray two-finger
                // gesture.
                .rotateGesturesEnabled(false)
                .tiltGesturesEnabled(false)
                .compassEnabled(false)
                // Natural Earth is public domain, so there is nothing to attribute
                // and no reason to spend screen space on a logo.
                .logoEnabled(false)
                .attributionEnabled(false),
        ).apply { onCreate(null) }
    }

    // MapView is a plain Android view with its own lifecycle contract; Compose
    // does not know about it, so the events are forwarded by hand.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            controller.detach()
            if (!mapView.isDestroyed) {
                // The observer may never have seen ON_PAUSE for this view (the
                // owner is still RESUMED when the tab is left), so pause first to
                // keep the order MapView expects: pause, stop, destroy.
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
                mapView.onStop()
                mapView.onDestroy()
            }
        }
    }

    // onLowMemory is the one call MapLibre needs that no lifecycle event carries — it
    // drops cached glyph atlases and rasterised tiles. Without it the app held all of
    // that under memory pressure and made itself a fatter target for the low-memory
    // killer than it needed to be. Registered only while the map is composed, since
    // that is the only time there is anything to drop.
    DisposableEffect(mapView) {
        val app = context.applicationContext
        val callbacks = object : ComponentCallbacks2 {
            // The RUNNING_* levels are deprecated because newer releases stop sending
            // them, but minSdk 30 phones still do, and this is the one that matters there.
            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && !mapView.isDestroyed) {
                    mapView.onLowMemory()
                }
            }

            override fun onLowMemory() {
                if (!mapView.isDestroyed) mapView.onLowMemory()
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        }
        app.registerComponentCallbacks(callbacks)
        onDispose { app.unregisterComponentCallbacks(callbacks) }
    }

    // The style is rebuilt when the palette changes so that switching to dark mode
    // recolours the map instead of leaving a light ocean under a dark UI.
    DisposableEffect(mapView, palette) {
        // Style loading is asynchronous and nothing cancels it, so a tab switch or a
        // dark-mode toggle mid-load used to let this callback land after detach() had
        // already nulled the controller's style — repopulating it, and then running
        // setFilter against a style belonging to a map that no longer exists.
        var disposed = false
        mapView.getMapAsync { map ->
            if (disposed) return@getMapAsync
            controller.attach(map, mapView)
            map.setStyle(PlacesMapStyle.builder(palette)) { style ->
                if (disposed) return@setStyle
                controller.onStyleLoaded(style)
                controller.applyStatuses(currentStatuses, currentLens, currentRegionActive)
                controller.applyVisa(currentVisaBands, currentVisaNoData)
                controller.applyRegion(currentRegionBands)
                controller.applyLabels(currentPlaces)
                controller.applySelection(currentSelectedCode, currentLens, currentRegionActive, currentRegionOutline)
            }
        }
        onDispose { disposed = true }
    }

    // Keyed on mapView alone, through rememberUpdatedState like every other
    // callback above: the listener is native (MapLibre), long-lived, and can
    // fire minutes after it was registered, so it must always read whatever
    // onTap is current *now* rather than whatever closure it happened to
    // capture at registration time.
    DisposableEffect(mapView) {
        val listener = MapLibreMap.OnMapClickListener { latLng ->
            val point = controller.screenLocationOf(latLng)
            val code = point?.let { controller.placeCodeAt(it, slopPx) }
            // A tap on open ocean clears the selection rather than doing nothing,
            // which is the cheapest possible way to dismiss the detail card.
            currentOnTap(code)
            true
        }
        mapView.getMapAsync { it.addOnMapClickListener(listener) }
        onDispose {
            if (!mapView.isDestroyed) {
                mapView.getMapAsync { it.removeOnMapClickListener(listener) }
            }
        }
    }

    // Saved as the camera settles rather than on dispose: by the time this composable
    // is disposed the MapView may already have been destroyed by the lifecycle
    // observer above, and reading cameraPosition off a destroyed map is not something
    // to rely on the two effects' teardown order to avoid.
    DisposableEffect(mapView) {
        var registered: MapLibreMap.OnCameraIdleListener? = null
        mapView.getMapAsync { map ->
            val listener = MapLibreMap.OnCameraIdleListener {
                val position = map.cameraPosition
                val target = position.target ?: return@OnCameraIdleListener
                currentOnCameraIdle(MapCamera(target.latitude, target.longitude, position.zoom))
            }
            registered = listener
            map.addOnCameraIdleListener(listener)
        }
        onDispose {
            val listener = registered
            if (listener != null && !mapView.isDestroyed) {
                mapView.getMapAsync { it.removeOnCameraIdleListener(listener) }
            }
        }
    }

    val mapDescription = stringResource(R.string.map_description)
    // The map is a canvas to TalkBack: the description also says where the same actions live.
    val mapAlternative = stringResource(R.string.map_a11y_alternative)
    val mapSpoken = "$mapDescription $mapAlternative"
    AndroidView(
        factory = { mapView },
        modifier = modifier.semantics {
            contentDescription = mapSpoken
        },
        update = {
            controller.applyStatuses(statuses, lens, regionActive)
            controller.applyVisa(visaBands, visaNoData)
            controller.applyRegion(regionBands)
            controller.applyLabels(places)
            controller.applySelection(selectedCode, lens, regionActive, regionOutline)
        },
    )
}

/**
 * What a tap opens in region mode, in place of [SelectedPlaceCard].
 *
 * The heatmap is answering "how done is this region", not "mark this place" —
 * so a tap here has nothing to toggle, only the region's name and completion
 * for the place that was tapped.
 */
@Composable
internal fun RegionInfoCard(info: RegionTapInfo, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                info.place.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                geoNameText(info.name).asString(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.map_region_card_done, info.been, info.total),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/**
 * The passport's own search, on the map: the same [Place.searchKey] match, capped so
 * the floating card stays a picker rather than becoming a second passport list.
 *
 * Twelve, not the five it started at: five results all fit inside the card's height
 * cap, so the cap and its scroll could never engage and a search for something broad
 * like "island" silently hid everything after the fifth match. Twelve overflows the
 * cap, which is the point — the list scrolls and the card's height stays fixed.
 */
internal const val MAP_SEARCH_LIMIT = 12

internal fun searchMapMatches(places: List<Place>, query: String): List<Place> {
    val needle = query.trim().foldForSearch()
    if (needle.isEmpty()) return emptyList()
    return places.filter { it.searchKey.contains(needle) }
        .sortedBy { it.sortKey }
        .take(MAP_SEARCH_LIMIT)
}

/**
 * The (slot, band) layers whose code set differs between two applied states. A key
 * missing on one side counts as empty, so a key that disappears is reported and gets
 * cleared, while an explicit empty set and an absent key are the same thing.
 */
internal fun changedRegionKeys(
    old: Map<RegionStyleKey, Set<String>>,
    new: Map<RegionStyleKey, Set<String>>,
): Set<RegionStyleKey> =
    (old.keys + new.keys).filterTo(mutableSetOf()) { old[it].orEmpty() != new[it].orEmpty() }

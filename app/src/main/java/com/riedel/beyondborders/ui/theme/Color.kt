package com.riedel.beyondborders.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.riedel.beyondborders.data.visa.VisaBand
import com.riedel.beyondborders.settings.MapBase
import com.riedel.beyondborders.settings.MapColors
import com.riedel.beyondborders.ui.places.RegionBand

/**
 * A hand-picked palette rather than Material You dynamic colour.
 *
 * The map is the app's centrepiece and it only works if "visited", "lived",
 * "wishlist" and "not yet" stay clearly distinguishable from each other and from
 * the ocean. Dynamic colour would re-tint those from the user's wallpaper and could
 * easily land on four shades of the same hue. So: fixed palette, deep azure for the
 * app, rose for lived, teal for wishlist.
 *
 * The three map statuses are repaintable from settings, but only from the vetted
 * list in [com.riedel.beyondborders.settings.MapHue] — which keeps the guarantee
 * dynamic colour would have cost, since every option on that list was checked
 * against these backgrounds and against the other options.
 */

// --- light ------------------------------------------------------------------
private val Azure40 = Color(0xFF135CC9)
private val Azure90 = Color(0xFFDCE7FF)
private val Azure10 = Color(0xFF001B45)
private val Slate40 = Color(0xFF4A6072)
private val Slate90 = Color(0xFFD6E4F0)
private val Slate10 = Color(0xFF071E2E)
private val Teal40 = Color(0xFF0F8A7E)
private val Teal90 = Color(0xFFA7F2E6)
private val Teal10 = Color(0xFF00201C)

val BeyondBordersLight = lightColorScheme(
    primary = Azure40,
    onPrimary = Color.White,
    primaryContainer = Azure90,
    onPrimaryContainer = Azure10,
    secondary = Slate40,
    onSecondary = Color.White,
    secondaryContainer = Slate90,
    onSecondaryContainer = Slate10,
    tertiary = Teal40,
    onTertiary = Color.White,
    tertiaryContainer = Teal90,
    onTertiaryContainer = Teal10,
    background = Color(0xFFF7F9FC),
    onBackground = Color(0xFF131A22),
    surface = Color(0xFFF7F9FC),
    onSurface = Color(0xFF131A22),
    surfaceVariant = Color(0xFFE1E6EE),
    onSurfaceVariant = Color(0xFF434A54),
    // The surface-container, surfaceBright/Dim and inverse roles are all set: an unset
    // one falls back to the M3 baseline lavender, which shows on default Cards, sheets
    // and unchecked switches. The M3 *Fixed accent roles are unused here and stay baseline.
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F5FA),
    surfaceContainer = Color(0xFFECF0F6),
    surfaceContainerHigh = Color(0xFFE5EAF2),
    surfaceContainerHighest = Color(0xFFDEE4ED),
    surfaceBright = Color(0xFFF7F9FC),
    surfaceDim = Color(0xFFD8DDE5),
    inverseSurface = Color(0xFF2A3139),
    inverseOnSurface = Color(0xFFEEF1F6),
    inversePrimary = Color(0xFFAEC6FF),
    outline = Color(0xFF74797F),
    outlineVariant = Color(0xFFC5CBD4),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
)

// --- dark -------------------------------------------------------------------
private val Azure80 = Color(0xFFAEC6FF)
private val Azure30 = Color(0xFF00458F)
private val Azure20 = Color(0xFF002E6B)
private val Slate80 = Color(0xFFB5C8DA)
private val Slate30 = Color(0xFF32485A)
private val Slate20 = Color(0xFF20323F)
private val Teal80 = Color(0xFF6ED6C6)
private val Teal30 = Color(0xFF006B60)
private val Teal20 = Color(0xFF00382F)

val BeyondBordersDark = darkColorScheme(
    primary = Azure80,
    onPrimary = Azure20,
    primaryContainer = Azure30,
    onPrimaryContainer = Azure90,
    secondary = Slate80,
    onSecondary = Slate20,
    secondaryContainer = Slate30,
    onSecondaryContainer = Slate90,
    tertiary = Teal80,
    onTertiary = Teal20,
    tertiaryContainer = Teal30,
    onTertiaryContainer = Teal90,
    background = Color(0xFF0E1319),
    onBackground = Color(0xFFE2E6EC),
    surface = Color(0xFF0E1319),
    onSurface = Color(0xFFE2E6EC),
    surfaceVariant = Color(0xFF3F4650),
    onSurfaceVariant = Color(0xFFC0C6D0),
    surfaceContainerLowest = Color(0xFF090D12),
    surfaceContainerLow = Color(0xFF151A21),
    surfaceContainer = Color(0xFF1A2028),
    surfaceContainerHigh = Color(0xFF242B34),
    surfaceContainerHighest = Color(0xFF2E363F),
    surfaceBright = Color(0xFF343B45),
    surfaceDim = Color(0xFF0E1319),
    inverseSurface = Color(0xFFE2E6EC),
    inverseOnSurface = Color(0xFF2A3139),
    inversePrimary = Azure40,
    outline = Color(0xFF8A9099),
    outlineVariant = Color(0xFF3F4650),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
)

/**
 * Card behind the Stats hero: a warm paper tint in light mode; dark and pure-black keep the
 * scheme's own raised surface. Text on it is the scheme's onSurfaceVariant, which measures
 * 7.9:1 on the paper tint (WCAG, computed), and the dark scheme's pairing is the stock one.
 */
private val HeroPaperLight = Color(0xFFF4F1EA)

fun heroCardColor(scheme: ColorScheme, dark: Boolean): Color = if (dark) scheme.surfaceContainerHigh else HeroPaperLight

fun heroCardContentColor(scheme: ColorScheme): Color = scheme.onSurfaceVariant

/**
 * Pure black variant for OLED screens.
 *
 * Based on [BeyondBordersDark] with neutral black backgrounds and stepped surface
 * containers so cards still separate, while the map's ocean goes to true black for
 * maximum OLED power savings. All accent roles stay unchanged.
 */
val BeyondBordersBlack = BeyondBordersDark.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF000000),
    surfaceDim = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0B0B0B),
    surfaceContainer = Color(0xFF121212),
    surfaceContainerHigh = Color(0xFF1B1B1B),
    surfaceContainerHighest = Color(0xFF242424),
    surfaceBright = Color(0xFF2A2A2A),
)

/**
 * Colours the map draws with. Kept out of [androidx.compose.material3.ColorScheme]
 * because MapLibre needs them as plain ints at style-build time, not as theme
 * lookups inside a composition.
 */
data class MapPalette(
    val ocean: Color,
    val unvisited: Color,
    val visited: Color,
    /**
     * A hue of its own, and deliberately not a tint of [visited].
     *
     * "Lived there" is a different answer, not a weaker version of visited, so a
     * tint would read as *less* visited. Rose is the default because this is by far
     * the rarest status, so it can afford to be the loudest colour on the map
     * without shouting over everything else.
     */
    val lived: Color,
    val wishlist: Color,
    val border: Color,
    val selectedOutline: Color,
    /** The opposite of [selectedOutline], drawn wider beneath it so the line reads on
     * any fill. Every selection outline on the map is a core line over a casing. */
    val selectedCasing: Color,
    /** Country name labels; a halo instead of the Compose pill's background,
     * since a SymbolLayer has no way to draw a rounded rect behind text. */
    val labelText: Color,
    val labelHalo: Color,
    /**
     * Labels drawn over status fills in dark mode use dark text with a light halo,
     * for legibility against the bright status colors. Light mode keeps the same
     * labels everywhere; only dark mode differentiates.
     */
    val labelTextOnMarked: Color,
    val labelHaloOnMarked: Color,
    /** The colours the visa lens paints with; see [VisaRamp]. */
    val visa: VisaRamp,
    /** The colours the region view paints with; see [RegionRamp]. */
    val region: RegionRamp,
)

/**
 * The visa lens' colour set: six named hues, one per band.
 *
 * A *categorical* scheme now, not a sequential one — [VisaBand] stopped being an
 * openness ramp when [VisaBand.ETA] and [VisaBand.VISA_ON_ARRIVAL] split apart, so
 * there is no longer one "harder" direction for intensity to carry. Green for
 * visa-free, blue for an ETA, orange for on-arrival, red for apply-first, indigo (pale
 * lavender in dark) for "check requirements" and a neutral grey for closed is the
 * nameable, memorable set — deliberately including green and red together, which the
 * ramp this replaced ruled out for exactly the red/green colour-vision-deficiency
 * collision that risks.
 *
 * That risk is why every value here is tuned, not just picked: green and red survive
 * simulated deuteranopia (the commonest dichromacy, and the one that confuses these
 * two hues specifically) by being pushed to opposite ends of the *lightness* range
 * that clears 3:1 against land — a bright, saturated green and a dark, desaturated
 * red, rather than two mid-tone versions of each. Lightness is what dichromacy leaves
 * alone, so two colours far enough apart in it stay tellable apart even when their
 * hues collapse. VisaRampTest asserts the result rather than trusting the theory: 3:1
 * against land and ocean, and no two bands closer than 1.15:1 apart under simulated
 * protanopia, deuteranopia or tritanopia.
 */
data class VisaRamp(
    val visaFree: Color,
    val eta: Color,
    val visaOnArrival: Color,
    val visaRequired: Color,
    val check: Color,
    val closed: Color,
    /**
     * Places this passport's dataset has no answer for at all — an "honest gap",
     * not a band: it never comes from a [VisaBand], only from a place absent from
     * [com.riedel.beyondborders.data.visa.VisaRegistry] entirely, so it stays a
     * plain field here rather than another [VisaBand.entries] case.
     */
    val noData: Color,
    /**
     * The selection outline while the lens is on.
     *
     * Its own value because [MapPalette.selectedOutline] was picked against the
     * status fills, not this set — the lens repaints every fill on the map, so it
     * repaints this too. Black in light mode, white in dark, over [selectedCasing].
     */
    val selectedOutline: Color,
    val selectedCasing: Color,
) {
    fun colorFor(band: VisaBand): Color = when (band) {
        VisaBand.VISA_FREE -> visaFree
        VisaBand.ETA -> eta
        VisaBand.VISA_ON_ARRIVAL -> visaOnArrival
        VisaBand.VISA_REQUIRED -> visaRequired
        VisaBand.CHECK -> check
        VisaBand.CLOSED -> closed
    }
}

/**
 * The palette for one theme.
 *
 * Not user-repaintable, unlike the status fills. A categorical set is only accessible
 * while every pair in it — not just adjacent ones — clears the same contrast and CVD
 * bars, which is a property of the whole set and not of any one colour, so there is
 * nothing here a per-colour picker could safely offer.
 */
private fun visaRamp(dark: Boolean): VisaRamp = VisaRamp(
    // The band fills are the dark-theme set in both themes: the light set was
    // retired on the device because the dark one reads better. Only the no-data
    // grey and the selection outline still differ, since those are chosen against
    // the base (a pale grey vanishes on light land) rather than being a band.
    visaFree = Color(0xFF308E47),
    eta = Color(0xFF50AADF),
    visaOnArrival = Color(0xFFF28B3C),
    visaRequired = Color(0xFFD35E64),
    check = Color(0xFFE5D6F5),
    closed = Color(0xFFCAC7CA),
    noData = if (dark) Color(0xFF9AA0A8) else Color(0xFF6B6D70),
    selectedOutline = if (dark) Color(0xFFF7FAFF) else Color(0xFF05080C),
    selectedCasing = if (dark) Color(0xFF05080C) else Color(0xFFF7FAFF),
)

/**
 * The region view's colours: each region gets its own hue, and each country in it
 * shows in how strong that hue is whether you have been there.
 *
 * The first version coloured by completion band alone (four colours), which left
 * almost every region the same "nothing yet" colour for anyone who had visited
 * little, so regions could not be told apart. Now identity is hue ([hues], one per
 * slot of [RegionSlots]) and "been" is strength ([BAND_ALPHA]: a fill alpha over
 * the unvisited land colour, so the land shows through a country not yet travelled).
 * Strength rather than a lightness step because the layers are pre-built per
 * (slot, band) at style time and an alpha is the one thing that reads the same on
 * every [MapBase].
 *
 * What [RegionRampTest] holds: the full-strength fill of every slot clears 3:1
 * against land and ocean on every base in both themes; every pair of slots is at
 * least 25 CIE76 apart in Lab; a been country is visibly stronger than one not yet
 * been to. What it does not hold, and cannot for eight categorical hues: every pair
 * surviving dichromacy simulation. Hue is therefore never the only carrier of
 * meaning: a grouped country's name is in the tap card and the legend does not rely on
 * telling two hues apart.
 */
data class RegionRamp(
    /** One full-strength colour per [RegionSlots] slot. */
    val hues: List<Color>,
    /** The neutral hue of the legend's strength swatches, and the map fill of a travelled
     * country that no group claims ([RegionSlots.UNGROUPED]). */
    val legendHue: Color,
    /** The region view's own selection outline; see [VisaRamp.selectedOutline] for
     * why the fixed [MapPalette.selectedOutline] would not have done here either.
     * Black in light mode, white in dark; [selectedCasing] sits under it to carry
     * the fills it vanishes on. */
    val selectedOutline: Color,
    /** The opposite of [selectedOutline], drawn wider beneath it so the line reads on
     * any fill. */
    val selectedCasing: Color,
) {
    /** The fill for [slot] at [band]'s strength, translucent over the land. */
    fun colorFor(slot: Int, band: RegionBand): Color =
        (if (slot == RegionSlots.UNGROUPED) legendHue else hues[slot]).copy(alpha = BAND_ALPHA.getValue(band))

    companion object {
        /** Faint until the country has been travelled, solid after. */
        val BAND_ALPHA: Map<RegionBand, Float> = mapOf(
            RegionBand.NOT_YET to 0.30f,
            RegionBand.BEEN to 1.0f,
        )
    }
}

/**
 * Which hue slot each region is drawn in. A fixed table rather than an index into
 * whatever list the stats come out in, so a region keeps its colour when the visited
 * set (and with it the sort order) changes. Neighbouring regions never share a slot;
 * [RegionRampTest] lists the adjacencies it checks. Antarctica and the open-ocean
 * bucket touch nothing, so their slots are arbitrary.
 */
object RegionSlots {
    const val COUNT = 8

    /** Not a hue: a travelled country that no group claims, drawn in the legend's neutral
     * so that it does not read as never visited. */
    const val UNGROUPED = COUNT

    val official: Map<String, Int> = mapOf(
        "Eastern Africa" to 0, "Northern Africa" to 1, "Western Africa" to 2,
        "Southern Africa" to 3, "Middle Africa" to 4,
        "Western Europe" to 5, "Northern Europe" to 6, "Southern Europe" to 7,
        "Eastern Europe" to 4,
        "Western Asia" to 3, "Central Asia" to 2, "Southern Asia" to 1,
        "Eastern Asia" to 0, "South-Eastern Asia" to 6,
        "Australia and New Zealand" to 5, "Melanesia" to 1, "Micronesia" to 4,
        "Polynesia" to 2,
        "Northern America" to 0, "Central America" to 2, "Caribbean" to 3,
        "South America" to 7,
        "Antarctica" to 4, "Seven seas (open ocean)" to 6,
    )

    /** Keyed by [com.riedel.beyondborders.data.place.NamedGroup.name]. */
    val informal: Map<String, Int> = mapOf(
        "Benelux" to 0, "Scandinavia" to 1, "Nordics" to 2, "Baltics" to 3,
        "British Isles" to 4, "Iberia" to 5, "Alpine states" to 6,
        "Visegrád / Central Europe" to 7, "Caucasus" to 0, "Levant" to 1,
        "Arabian Peninsula / Gulf" to 2, "Maghreb" to 3, "Horn of Africa" to 4,
        "Indochina" to 5, "The Stans" to 6, "Balkans" to 4,
    )

    /** Slot 0 for a name the table does not know, so a new region degrades to a
     * colour rather than a crash; the tests fail first. */
    fun forOfficial(region: String): Int = official[region] ?: 0
    fun forInformal(group: String): Int = informal[group] ?: 0
}

private fun regionRamp(dark: Boolean): RegionRamp = if (dark) {
    RegionRamp(
        hues = listOf(
            Color(0xFF4F8FE8), Color(0xFFE8913A), Color(0xFF5BB55F), Color(0xFFE0609A),
            Color(0xFFB58AEF), Color(0xFF2EC0CC), Color(0xFFD8C23A), Color(0xFFF0675C),
        ),
        legendHue = Color(0xFFB8C0CC),
        selectedOutline = Color(0xFFF7FAFF),
        selectedCasing = Color(0xFF05080C),
    )
} else {
    RegionRamp(
        hues = listOf(
            Color(0xFF1F5FBF), Color(0xFFB35400), Color(0xFF2E7D32), Color(0xFFB0245C),
            Color(0xFF7B2FBE), Color(0xFF0E7C86), Color(0xFF8A6D00), Color(0xFFB3261E),
        ),
        legendHue = Color(0xFF4A5260),
        selectedOutline = Color(0xFF05080C),
        selectedCasing = Color(0xFFF7FAFF),
    )
}

/**
 * The palette the map draws with, for one theme, one set of chosen hues and one
 * chosen background.
 *
 * Border and selection stay fixed regardless of [base]: they were picked against
 * the default background and every [MapBase] pair sits close enough in luminance
 * that they hold up unchanged — see [MapBase].
 *
 * When [pureBlack] is true and [dark] is true and [base] is the default, the map
 * uses true black water and very dark land for OLED power savings. A user-picked
 * non-default base is left alone.
 */
fun mapPalette(dark: Boolean, colors: MapColors, base: MapBase = MapBase.DEFAULT, pureBlack: Boolean = false): MapPalette {
    val oceanColor: Color
    val landColor: Color
    if (dark && pureBlack && base == MapBase.DEFAULT) {
        oceanColor = Color(0xFF000000)
        landColor = Color(0xFF242424)
    } else {
        oceanColor = Color(base.oceanArgb(dark))
        landColor = Color(base.landArgb(dark))
    }
    // For pure black mode, use a brighter border to maintain visibility against
    // black water (0xFF000000) and very dark land (0xFF242424, 1.35:1 against the
    // water; the old 0xFF1A1A1A was 1.21:1).
    val borderColor = if (dark && pureBlack && base == MapBase.DEFAULT) {
        Color(0xFF627282)
    } else if (dark) {
        Color(0xFF4C5663)
    } else {
        Color(0xFFA9B4C2)
    }

    return MapPalette(
    ocean = oceanColor,
    unvisited = landColor,
    visited = Color(colors.visited.argb(dark)),
    lived = Color(colors.lived.argb(dark)),
    wishlist = Color(colors.wishlist.argb(dark)),
    border = borderColor,
    selectedOutline = if (dark) Color(0xFFDCE7FF) else Color(0xFF0B2C63),
    selectedCasing = if (dark) Color(0xFF05080C) else Color(0xFFF7FAFF),
    labelText = if (dark) Color(0xFFF2F5FA) else Color(0xFF10151C),
    labelHalo = if (dark) Color(0xFF10151C) else Color(0xFFF2F5FA),
    // Text on a status fill follows the fill's lightness, not the theme's text colour: light
    // mode fills are the dark, saturated hues (2.6-4.4:1 against near-black text, 4.2-7.0:1
    // against white), dark mode fills are the lighter ones (4.7-8.6:1 against near-black).
    // MapColorsTest pins this for every MapHue. The halo is the opposite tone, translucent,
    // because a solid ring read as a heavy outline around every marked label.
    labelTextOnMarked = if (dark) Color(0xFF101010) else Color(0xFFFFFFFF),
    labelHaloOnMarked = if (dark) Color(0xB3E8ECEF) else Color(0x8010151C),
    visa = visaRamp(dark),
    region = regionRamp(dark),
)
}

// Derived from MapColors.DEFAULT rather than spelled out again, so the palette the
// app opens with and the palette "reset" returns to cannot drift apart.
val MapPaletteLight = mapPalette(dark = false, colors = MapColors.DEFAULT)
val MapPaletteDark = mapPalette(dark = true, colors = MapColors.DEFAULT)

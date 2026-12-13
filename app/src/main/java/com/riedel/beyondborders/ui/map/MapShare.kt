package com.riedel.beyondborders.ui.map

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.visa.VisaBand
import com.riedel.beyondborders.ui.UiText
import com.riedel.beyondborders.ui.places.TravelStats
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The style in which the snapshot's caption is drawn.
 *
 * Four discrete variants rather than one parameterised layout ([VISA] is the bar
 * layout over a lens-coloured map, with its own caption and legend). They share the
 * brand furniture — [drawLogoTile], [wordmarkPaint], [drawProgressBar] — but not a
 * layout: the bar is a two-column footer under a gradient scrim, the stamp
 * measures its own text to size a badge, and stats-only skips the map bitmap
 * entirely and composes a full card. Parameterising the rest would mean a layout
 * engine for three fixed cases.
 */
enum class ShareCardStyle(@StringRes val labelRes: Int) {
    BAR(R.string.share_style_bar_label),
    STAMP(R.string.share_style_stamp_label),
    STATS_ONLY(R.string.share_style_stats_label),
    VISA(R.string.share_style_visa_label),
}

/** Everything the card is drawn from, captured together when Share is tapped so later state changes cannot disagree with the frozen map pixels. */
internal class ShareFrozen(
    /** The bitmap currently shown: [shown] or [hidden] (or a fallback re-snapshot). */
    val bitmap: Bitmap,
    val stats: TravelStats,
    val info: ShareMapInfo,
    val wantHidden: Boolean = false,
    /** The map with the wish list painted, and with it hidden; both taken when Share is tapped. */
    val shown: Bitmap = bitmap,
    val hidden: Bitmap? = null,
    /** The hidden variant is still being captured; the Want switch waits for it. */
    val hiddenPending: Boolean = false,
) {
    fun with(bitmap: Bitmap = this.bitmap, wantHidden: Boolean = this.wantHidden, hidden: Bitmap? = this.hidden, hiddenPending: Boolean = this.hiddenPending) =
        ShareFrozen(bitmap, stats, info, wantHidden, shown, hidden, hiddenPending)

    /** Hands the pixels back; only for a sheet that was dismissed without sharing. */
    fun recycleAll() {
        listOfNotNull(bitmap, shown, hidden).distinct().forEach { if (!it.isRecycled) it.recycle() }
    }
}

/** Whether a second, wish-list-free capture would differ from the first at all. */
internal fun wantVariantNeeded(stats: TravelStats, info: ShareMapInfo): Boolean =
    stats.wishlist > 0 && info.lens == null && !info.regionActive

/** The held bitmap for the switch's value, or null when that variant is not held (fall back to a re-snapshot). */
internal fun <T : Any> pickWantVariant(show: Boolean, shown: T, hidden: T?): T? = if (show) shown else hidden

/** What [attempted] becomes after [action]: a revert forgets it so the next toggle is a fresh attempt. */
internal fun nextAttempted(action: WantResnap, attempted: Boolean?, showWant: Boolean): Boolean? = when (action) {
    WantResnap.SNAPSHOT -> showWant
    WantResnap.REVERT -> null
    WantResnap.NONE -> attempted
}

/** The sheet's two switches. */
internal data class ShareOptions(val showWant: Boolean = true, val showLegend: Boolean = true)

/** What the map snapshot is showing, so the legend can name what is painted on it. */
internal data class ShareLens(
    val bandCounts: Map<VisaBand, Int>,
    val bandColors: Map<VisaBand, Int>,
    val noDataCount: Int,
    val noDataColor: Int,
)

/** The active map palette's status colours (ARGB), plus the lens when it is on. */
internal data class ShareMapInfo(
    val visitedColor: Int,
    val livedColor: Int,
    val wishlistColor: Int,
    val lens: ShareLens? = null,
    /** The region heatmap repaints every fill, so neither legend would be true. */
    val regionActive: Boolean = false,
)

internal data class ShareLegendItem(val color: Int, @StringRes val labelRes: Int, val count: Int)

/** The project address printed in the stats card's footer. */
internal const val SHARE_PROJECT_URL = "github.com/Riedel-David/Beyond-Borders"


/**
 * How long a shared snapshot stays readable in the cache.
 *
 * Long enough for a mail sitting in drafts overnight to still find its attachment,
 * short enough that the cache does not accumulate — and these are cache files, so the
 * system is free to reclaim them sooner under pressure regardless.
 */
private const val SHARE_RETENTION_MS = 24L * 60 * 60 * 1000

/**
 * The app's own palette, repeated here as plain ints.
 *
 * A shared image is not themed: it must look the same whichever palette or
 * light/dark mode the phone is in, so it does not read `MaterialTheme`. These are
 * the launcher icon's gradient (`ic_launcher_background.xml`) and `Teal40`, so the
 * card and the icon on it are the same brand rather than two.
 *
 * Packed literals rather than `Color.rgb`: these are top-level, so they initialise
 * this file's class, and `android.graphics` is a throwing stub in host-JVM tests —
 * one `Color.rgb` here takes the pure text builders' tests down with it.
 */
internal val BrandAzure = 0xFF1E6FE3.toInt()
internal val BrandDeep = 0xFF0A2E67.toInt()
private val BrandTeal = 0xFF0F8A7E.toInt()
internal val BrandInk = 0xFF070B14.toInt()

/** Letterspaced, so it reads as a wordmark rather than as a sentence. */
internal const val WORDMARK = "BEYOND BORDERS"

/**
 * The detail line: what was counted, without repeating the percentage that every
 * style already shows in a bigger size. "been", not "visited": a place lived in
 * must count here too, matching every other count this app shows.
 */
internal fun mapShareDetail(stats: TravelStats): UiText =
    UiText.Plural(
        R.plurals.share_detail, stats.continentsTouched,
        stats.been, stats.total, stats.continentsTouched,
    )

/**
 * Short form for the stamp: percentage and fraction only.
 */
internal fun mapShareStamp(stats: TravelStats): UiText =
    UiText.Res(R.string.share_stamp, stats.percent, stats.been, stats.total)

/**
 * The three figures the stats card puts in tiles, as value-and-label pairs.
 *
 * The third tile earns its place: somewhere lived is the rarer and more
 * interesting fact, so it displaces the wish list whenever there is one.
 */
internal fun shareStatTiles(stats: TravelStats, showWant: Boolean = true): List<Pair<String, UiText>> = listOfNotNull(
    "${stats.been}" to UiText.Res(R.string.share_tile_places_been),
    "${stats.continentsTouched}" to UiText.Res(R.string.share_tile_continents),
    when {
        stats.lived > 0 -> "${stats.lived}" to UiText.Res(R.string.share_tile_lived)
        showWant -> "${stats.wishlist}" to UiText.Res(R.string.share_tile_wishlist)
        else -> null
    },
)

/** The same "26 of 195" form every template uses; the stats card's hero line. */
internal fun shareCountOf(stats: TravelStats): UiText = UiText.Res(R.string.share_stat_of, stats.been, stats.total)

/** The visa style's caption: what the lens says, in place of the travel detail line. */
internal fun mapShareVisaDetail(lens: ShareLens): UiText {
    val free = lens.bandCounts[VisaBand.VISA_FREE] ?: 0
    return UiText.Plural(R.plurals.share_visa_free, free, free)
}

/**
 * The legend's entries, in the colours the map snapshot was painted with.
 *
 * Reuses [legendEntries] (the on-screen travel legend: "Visited is always listed
 * (even at 0, as before); lived and wanted only once they paint something") and, for
 * the lens, [VisaBand.entries] filtered the way `VisaLegend` does ("a band with no
 * places gets no dot"), so a card never names a colour the map does not use. The
 * legend follows what the snapshot shows, not the chosen style: a bar over a
 * lens-coloured map needs the lens legend too.
 */
internal fun shareLegendItems(stats: TravelStats, info: ShareMapInfo, options: ShareOptions): List<ShareLegendItem> {
    if (!options.showLegend || info.regionActive) return emptyList()
    val lens = info.lens
    if (lens != null) {
        return buildList {
            VisaBand.entries.forEach { band ->
                val count = lens.bandCounts[band] ?: 0
                val color = lens.bandColors[band]
                if (count > 0 && color != null) add(ShareLegendItem(color, band.labelRes, count))
            }
            if (lens.noDataCount > 0) add(ShareLegendItem(lens.noDataColor, R.string.visa_band_no_data, lens.noDataCount))
        }
    }
    return legendEntries(stats)
        .filter { it.status != LegendStatus.WANTED || options.showWant }
        .map {
            val color = when (it.status) {
                LegendStatus.VISITED -> info.visitedColor
                LegendStatus.LIVED -> info.livedColor
                LegendStatus.WANTED -> info.wishlistColor
            }
            ShareLegendItem(color, it.status.labelRes, it.count)
        }
}

/**
 * Decides when a re-snapshot after a style change may be taken. A filter change is
 * applied on the next frame and the tiles are re-built on a worker thread, so a
 * snapshot requested straight after `setFilter` still captures the old colours.
 * It is safe once a frame has started *after* the change and the map then reports
 * idle; [onTimeout] is the fallback so a quiet map can never hang the sheet.
 * Each call returns true at most once overall: the moment to capture.
 */
internal class SnapshotGate(private val framesRequired: Int = 1) {
    private var frameStarts = 0
    private var fired = false

    fun onFrameStart() { frameStarts++ }

    fun onIdle(): Boolean = fire(frameStarts >= framesRequired)

    fun onTimeout(): Boolean = fire(true)

    private fun fire(allowed: Boolean): Boolean {
        if (!allowed || fired) return false
        fired = true
        return true
    }
}

// --- layout maths (pure, host-tested) ----------------------------------------

/**
 * The options a render must use. The map bitmap either has the wish list painted on
 * it or not, and that is a fact about its pixels, so for the map styles it overrides
 * the switch: the legend and the pixels can then never disagree, even in the moment
 * between flipping the switch and the re-taken snapshot arriving. The statistics
 * card has no map and follows the switch directly.
 */
internal fun effectiveShareOptions(style: ShareCardStyle, chosen: ShareOptions, bitmapHidesWant: Boolean): ShareOptions =
    if (style == ShareCardStyle.STATS_ONLY) chosen else chosen.copy(showWant = !bitmapHidesWant)

/** How long after a snapshot (or a filter restore) its own frame may still be in flight. */
internal const val SNAPSHOT_STALE_WINDOW_MS = 1000L

/**
 * A capture waits for a rendered frame when it changes the layer, or when the last
 * restore was so recent that its frame may not have been drawn. Later than that the
 * restore has long been rendered, and waiting would only burn the 1.2 s timeout on a
 * map that is idle (that was the slow Share open).
 */
internal fun snapshotNeedsWait(hidesLayer: Boolean, msSinceRestore: Long?): Boolean =
    hidesLayer || (msSinceRestore != null && msSinceRestore < SNAPSHOT_STALE_WINDOW_MS)

/**
 * Frame starts to see before idle counts. Straight after another snapshot, that
 * snapshot's own frame is still in flight: its start and idle would otherwise be taken
 * for the frame that follows the filter change, capturing the old colours (the twin
 * then equalled the shown bitmap and the wish list never disappeared). One more start
 * proves a frame began after the change.
 */
internal fun snapshotFramesRequired(msSinceLastSnapshot: Long?): Int =
    if (msSinceLastSnapshot != null && msSinceLastSnapshot < SNAPSHOT_STALE_WINDOW_MS) 2 else 1

/** What the sheet does about a Want switch whose value the map bitmap does not yet match. */
internal enum class WantResnap { NONE, SNAPSHOT, REVERT }

/**
 * One attempt per requested value, never an automatic retry: a re-snapshot that
 * ended without changing the bitmap ([attempted] is still the switch's value) puts
 * the switch back instead of asking again, so a failing map cannot loop.
 */
internal fun wantResnapAction(
    style: ShareCardStyle,
    resnapping: Boolean,
    showWant: Boolean,
    wantHidden: Boolean,
    attempted: Boolean?,
): WantResnap = when {
    style == ShareCardStyle.STATS_ONLY || resnapping || showWant != wantHidden -> WantResnap.NONE
    attempted == showWant -> WantResnap.REVERT
    else -> WantResnap.SNAPSHOT
}

/** The Want switch changes the statistics card only through its third tile, which is the lived tile once anything is lived. */
internal fun wantSwitchEnabled(style: ShareCardStyle, lensOn: Boolean, stats: TravelStats): Boolean =
    if (style == ShareCardStyle.STATS_ONLY) stats.lived == 0 else !lensOn && style != ShareCardStyle.VISA

/** The Visa Lens style only makes sense while the map shows the lens. */
internal fun shareStyleAvailable(style: ShareCardStyle, lensOn: Boolean): Boolean =
    style != ShareCardStyle.VISA || lensOn

/** What the sheet opens on: the lens card when the map is showing the lens, else the bar. */
internal fun defaultShareStyle(lensOn: Boolean): ShareCardStyle =
    if (lensOn) ShareCardStyle.VISA else ShareCardStyle.BAR

/** Factor that brings the card's longer side down to [maxLongSide] for the preview; never enlarges. */
internal fun previewScale(style: ShareCardStyle, snapshotWidth: Int, snapshotHeight: Int, maxLongSide: Int = 900): Float {
    val (w, h) = if (style == ShareCardStyle.STATS_ONLY) STATS_CARD_WIDTH to STATS_CARD_HEIGHT else snapshotWidth to snapshotHeight
    val longSide = maxOf(w, h)
    return if (longSide <= 0) 1f else (maxLongSide.toFloat() / longSide).coerceAtMost(1f)
}

/**
 * Greedy wrap of legend items into rows: indices per row, each row at most
 * [maxWidth] wide with [gap] between items. An item wider than the row sits alone
 * (its text is shrunk to fit by the caller), so no item is ever dropped.
 */
internal fun legendRows(widths: List<Float>, maxWidth: Float, gap: Float): List<List<Int>> {
    val rows = mutableListOf<MutableList<Int>>()
    var used = 0f
    widths.forEachIndexed { i, wd ->
        val current = rows.lastOrNull()
        if (current != null && used + gap + wd <= maxWidth) {
            current.add(i)
            used += gap + wd
        } else {
            rows.add(mutableListOf(i))
            used = wd
        }
    }
    return rows
}

/** Vertical block a [rows]-row legend takes. */
internal fun legendBlockHeight(rows: Int, lineHeight: Float, rowGap: Float): Float =
    if (rows <= 0) 0f else rows * lineHeight + (rows - 1) * rowGap

/**
 * Where the caption bar's parts sit, top to bottom: solid footer, legend rows, the
 * logo row, the progress rule at the very edge. Everything is derived from the
 * bitmap size so the whole footer, whatever the legend needs, ends exactly at [h].
 */
internal data class BarMetrics(
    val pad: Float,
    val tile: Float,
    val rule: Float,
    val footerTop: Float,
    val legendTop: Float,
    val tileTop: Float,
    /** The legend height that actually fits; less than asked on a short bitmap. */
    val legendHeight: Float = 0f,
)

internal fun captionBarMetrics(w: Float, h: Float, legendHeight: Float): BarMetrics {
    val pad = w * 0.055f
    val tile = w * 0.115f
    val rule = (h * 0.005f).coerceAtLeast(3f)
    val padTop = pad * 0.7f
    // Space the legend may take: what the bitmap has left above the logo row. On a
    // short (landscape) bitmap that can be none, and the legend is then dropped
    // rather than allowed to overlap the row or run off the top.
    val fixed = padTop + tile + pad + rule
    val legendGap = pad * 0.45f
    val room = (h - fixed - legendGap).coerceAtLeast(0f)
    val fitted = if (legendHeight > 0f && legendHeight <= room) legendHeight else 0f
    val gap = if (fitted > 0f) legendGap else 0f
    val footerTop = (h - (fixed + fitted + gap)).coerceAtLeast(0f)
    val tileTop = (h - rule - pad - tile).coerceAtLeast(footerTop)
    val legendTop = (footerTop + padTop).coerceAtMost(tileTop)
    return BarMetrics(pad, tile, rule, footerTop, legendTop, tileTop, fitted)
}

/** Width the bar's left text may use: what is left between the logo tile and the right-hand figure. */
internal fun captionBarTextBudget(w: Float, pad: Float, tile: Float, rightWidth: Float): Float =
    (w - pad - rightWidth - pad - (pad + tile + pad * 0.55f)).coerceAtLeast(0f)

/** The corner badge's rectangle and the pieces inside it. */
internal data class BadgeMetrics(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val padIn: Float,
    val legendTop: Float,
)

/**
 * A badge sized to its widest content, clamped so it can never leave the bitmap:
 * the text and legend are fitted to [badgeContentMax] by the caller, and this
 * function clamps again as the last line of defence.
 */
internal fun cornerBadgeMetrics(
    w: Float,
    tile: Float,
    textWidth: Float,
    legendWidth: Float,
    legendHeight: Float,
): BadgeMetrics {
    val inset = w * 0.04f
    val padIn = tile * 0.32f
    val headerWidth = tile + padIn * 0.75f + textWidth
    val width = (padIn * 2 + maxOf(headerWidth, legendWidth)).coerceAtMost(w - 2 * inset)
    val legendGap = if (legendHeight > 0f) padIn * 0.8f else 0f
    val height = padIn * 2 + tile + legendGap + legendHeight
    return BadgeMetrics(inset, inset, width, height, padIn, inset + padIn + tile + legendGap)
}

/** Widest a badge's content may be: the bitmap less the inset and padding on both sides. */
internal fun badgeContentMax(w: Float, tile: Float): Float = w - 2 * w * 0.04f - 2 * tile * 0.32f

/** The stats card's bottom: coverage lines, then the project URL on the last line. */
internal data class StatsFooterMetrics(val separatorY: Float, val linesTop: Float, val urlTop: Float)

internal fun statsFooterMetrics(w: Float, h: Float, pad: Float, lineGap: Float, lines: Int, urlLineHeight: Float): StatsFooterMetrics {
    val urlTop = h - pad * 0.5f - urlLineHeight
    val linesBottom = if (lines > 0) urlTop - w * 0.025f else urlTop
    val linesTop = linesBottom - lineGap * lines
    return StatsFooterMetrics(linesTop - w * 0.045f, linesTop, urlTop)
}

// --- brand furniture --------------------------------------------------------

/**
 * Draws the launcher icon as a rounded tile of [size] at [left], [top].
 *
 * The real icon rather than a hand-drawn copy, so the globe on a shared card can
 * never drift from the one on the home screen. An adaptive icon is 108 units wide
 * but only its middle 72 are guaranteed visible, so it is drawn 1.5× the tile and
 * centre-cropped — the same framing every launcher mask applies.
 */
internal fun drawLogoTile(canvas: Canvas, logo: Drawable?, left: Float, top: Float, size: Float) {
    val radius = size * 0.28f
    val save = canvas.save()
    canvas.clipPath(
        Path().apply {
            addRoundRect(left, top, left + size, top + size, radius, radius, Path.Direction.CW)
        }
    )
    if (logo != null) {
        val bleed = size * 0.25f
        logo.setBounds(
            (left - bleed).toInt(),
            (top - bleed).toInt(),
            (left + size + bleed).toInt(),
            (top + size + bleed).toInt(),
        )
        logo.draw(canvas)
    } else {
        // The icon is in this APK, so null means a resource lookup failed rather
        // than an icon-less install; a brand-coloured tile keeps the layout intact.
        canvas.drawColor(BrandAzure)
    }
    canvas.restoreToCount(save)
}

internal fun wordmarkPaint(textSize: Float, alpha: Int): Paint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(alpha, 255, 255, 255)
        this.textSize = textSize
        letterSpacing = 0.16f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

/** Heavier than [Typeface.DEFAULT_BOLD]; for the numbers that carry a card. */
internal fun numberPaint(textSize: Float, alpha: Int = 255): Paint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(alpha, 255, 255, 255)
        this.textSize = textSize
        typeface = Typeface.create(Typeface.SANS_SERIF, 800, false)
    }

internal fun bodyPaint(textSize: Float, alpha: Int): Paint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(alpha, 255, 255, 255)
        this.textSize = textSize
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

/**
 * [text] unchanged if it fits [maxWidth]; otherwise shrinks [paint]'s size (down to
 * 70%; the caller resets it per line) and, if it
 * still doesn't fit, truncates with an ellipsis.
 */
internal fun fitToWidth(text: String, paint: Paint, maxWidth: Float): String {
    val minSize = paint.textSize * 0.7f
    while (paint.measureText(text) > maxWidth && paint.textSize > minSize) {
        paint.textSize = paint.textSize * 0.95f
    }
    if (paint.measureText(text) <= maxWidth) return text
    val ellipsis = "\u2026"
    val room = maxWidth - paint.measureText(ellipsis)
    val count = paint.breakText(text, true, room.coerceAtLeast(0f), null)
    return text.take(count).trimEnd() + ellipsis
}

/** Height of one line of [this] paint, ascent to descent. */
internal fun Paint.lineHeight(): Float = fontMetrics.let { it.descent - it.ascent }

/**
 * Draws two lines of text stacked at [x], with the pair's centre at [centerY].
 *
 * Every style here is a small label over or under a big number, and each needs the
 * pair centred against something else — a logo tile, a stat tile — rather than
 * against the bitmap. Doing that per style got the second baseline wrong (a
 * baseline already includes its own ascent, so advancing by a whole line height
 * counts one ascent twice), which is why this is one function and not three.
 */
private fun drawTwoLines(
    canvas: Canvas,
    x: Float,
    centerY: Float,
    first: Pair<String, Paint>,
    second: Pair<String, Paint>,
    gap: Float = 0f,
) {
    val (topText, topPaint) = first
    val (bottomText, bottomPaint) = second
    val blockHeight = topPaint.lineHeight() + gap + bottomPaint.lineHeight()
    val topBaseline = centerY - blockHeight / 2f - topPaint.fontMetrics.ascent
    canvas.drawText(topText, x, topBaseline, topPaint)
    canvas.drawText(
        bottomText,
        x,
        topBaseline + topPaint.fontMetrics.descent + gap - bottomPaint.fontMetrics.ascent,
        bottomPaint,
    )
}

/**
 * Centre-aligned text is centred on its measured width, and [Paint.letterSpacing]
 * puts a gap after the last glyph too, so a letterspaced label centres visibly left
 * of where it should. Half that trailing gap, to add back.
 */
private fun Paint.letterSpacingNudge(): Float = textSize * letterSpacing / 2f

/**
 * A rounded track with the visited fraction filled in an azure-to-teal gradient —
 * the percentage said twice, once as a number and once as a length, so the image
 * carries its claim even at thumbnail size.
 */
private fun drawProgressBar(
    canvas: Canvas,
    left: Float,
    top: Float,
    right: Float,
    height: Float,
    percent: Int,
) {
    val radius = height / 2f
    canvas.drawRoundRect(
        left, top, right, top + height, radius, radius,
        // Was alpha 38, which vanished against the card's dark blue at thumbnail size;
        // a hairline outline keeps the empty part of the bar readable as a bar.
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(96, 255, 255, 255) },
    )
    canvas.drawRoundRect(
        left, top, right, top + height, radius, radius,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = (height * 0.08f).coerceAtLeast(1f)
        },
    )
    if (percent <= 0) return
    // At least one round cap's worth of width, so a 1% mark is a visible dot
    // rather than a sliver the round rect swallows.
    val fillRight = (left + (right - left) * percent / 100f).coerceAtLeast(left + height)
    canvas.drawRoundRect(
        left, top, fillRight, top + height, radius, radius,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                left, top, fillRight, top + height,
                BrandAzure, BrandTeal, Shader.TileMode.CLAMP,
            )
        },
    )
}

// --- legend -----------------------------------------------------------------

/** A legend measured and wrapped, ready to draw; null parts are never needed. */
private class LegendLayout(
    val labels: List<String>,
    val paints: List<Paint>,
    val rows: List<List<Int>>,
    val widths: List<Float>,
    val dot: Float,
    val dotGap: Float,
    val gap: Float,
    val rowGap: Float,
    val lineHeight: Float,
) {
    val height: Float get() = legendBlockHeight(rows.size, lineHeight, rowGap)
    val widest: Float
        get() = rows.maxOfOrNull { row -> row.sumOf { widths[it].toDouble() }.toFloat() + gap * (row.size - 1) } ?: 0f
}

/**
 * Measures [items] at [textSize] and wraps them into rows of at most [maxWidth].
 * Each label is shrunk or ellipsised on its own copy of the paint so nothing is
 * wider than a row; "Been 26" is the same chip text the on-screen legend uses.
 */
private fun layoutLegend(context: Context, items: List<ShareLegendItem>, textSize: Float, maxWidth: Float): LegendLayout? {
    if (items.isEmpty()) return null
    val dot = textSize * 0.9f
    val dotGap = textSize * 0.4f
    val gap = textSize * 1.3f
    val labels = mutableListOf<String>()
    val paints = mutableListOf<Paint>()
    val widths = mutableListOf<Float>()
    items.forEach { item ->
        val paint = bodyPaint(textSize, 235)
        val text = fitToWidth(
            context.getString(R.string.map_legend_chip, context.getString(item.labelRes), item.count),
            paint, (maxWidth - dot - dotGap).coerceAtLeast(0f),
        )
        labels.add(text)
        paints.add(paint)
        widths.add(dot + dotGap + paint.measureText(text))
    }
    val lineHeight = maxOf(paints.maxOf { it.lineHeight() }, dot)
    return LegendLayout(labels, paints, legendRows(widths, maxWidth, gap), widths, dot, dotGap, gap, textSize * 0.35f, lineHeight)
}

private fun drawLegend(canvas: Canvas, legend: LegendLayout, items: List<ShareLegendItem>, left: Float, top: Float) {
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(190, 255, 255, 255)
        strokeWidth = (legend.dot * 0.1f).coerceAtLeast(1f)
    }
    legend.rows.forEachIndexed { rowIndex, row ->
        val rowTop = top + rowIndex * (legend.lineHeight + legend.rowGap)
        val midY = rowTop + legend.lineHeight / 2f
        var x = left
        row.forEach { i ->
            fill.color = items[i].color
            canvas.drawCircle(x + legend.dot / 2f, midY, legend.dot / 2f, fill)
            canvas.drawCircle(x + legend.dot / 2f, midY, legend.dot / 2f, ring)
            val paint = legend.paints[i]
            canvas.drawText(
                legend.labels[i],
                x + legend.dot + legend.dotGap,
                midY - (paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2f,
                paint,
            )
            x += legend.widths[i] + legend.gap
        }
    }
}

// --- map overlays -----------------------------------------------------------

/**
 * Burns a caption into [bitmap] using the chosen [style], returning a new bitmap.
 * A drawn-in caption travels with the image through any app that strips text
 * metadata or crops the share sheet's preview; overlaid chrome would not.
 */
private fun withCaption(
    context: Context,
    bitmap: Bitmap,
    style: ShareCardStyle,
    stats: TravelStats,
    logo: Drawable?,
    options: ShareOptions,
    info: ShareMapInfo,
): Bitmap {
    val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(out)
    val legendItems = shareLegendItems(stats, info, options)
    // The visa caption needs the lens; with it off the style falls back to the plain bar.
    val visaLens = if (style == ShareCardStyle.VISA) info.lens else null
    when (style) {
        ShareCardStyle.BAR, ShareCardStyle.VISA ->
            drawCaptionBar(context, canvas, out.width, out.height, stats, logo, legendItems, visaLens)
        ShareCardStyle.STAMP -> drawCornerBadge(context, canvas, out.width, stats, logo, legendItems)
        ShareCardStyle.STATS_ONLY -> Unit // Never wraps a map bitmap; see mapShareStatsCard.
    }
    return out
}

/**
 * The bottom caption: a solid footer, the legend, then the icon and wordmark on the
 * left, the percentage on the right, and a hairline progress rule along the very edge.
 *
 * Solid rather than the gradient scrim it used to be: any fade that is not opaque
 * lets the map's own labels (Mauritania, Chad) show through behind the text. The
 * edge is marked with a one-pixel highlight so it reads as a deliberate bar, not a crop.
 */
private fun drawCaptionBar(
    context: Context,
    canvas: Canvas,
    width: Int,
    height: Int,
    stats: TravelStats,
    logo: Drawable?,
    legendItems: List<ShareLegendItem>,
    visaLens: ShareLens?,
) {
    val w = width.toFloat()
    val h = height.toFloat()
    val pad0 = w * 0.055f
    val tile0 = w * 0.115f
    val legend = layoutLegend(context, legendItems, tile0 * 0.24f, w - 2 * pad0)
    val m = captionBarMetrics(w, h, legend?.height ?: 0f)
    val pad = m.pad
    val tile = m.tile

    canvas.drawRect(0f, m.footerTop, w, h, Paint().apply { color = BAR_FOOTER })
    canvas.drawRect(
        0f, m.footerTop, w, m.footerTop + 1f,
        Paint().apply { color = Color.argb(60, 255, 255, 255) },
    )
    if (legend != null && m.legendHeight > 0f) drawLegend(canvas, legend, legendItems, pad, m.legendTop)

    drawLogoTile(canvas, logo, pad, m.tileTop, tile)
    val tileMid = m.tileTop + tile / 2f

    // The label goes above the number: right-aligned small caps read as a heading
    // for it, and the number then sits on the tile's own centre line. The visa
    // style says its figure in the caption instead, so it has no right-hand column.
    val capsPaint = wordmarkPaint(tile * 0.19f, 165).apply { textAlign = Paint.Align.RIGHT }
    val percentPaint = numberPaint(tile * 0.56f).apply { textAlign = Paint.Align.RIGHT }
    val percentText = "${stats.percent}%"
    val capsText = context.getString(R.string.share_of_the_world_caps)
    var rightWidth = 0f
    if (visaLens == null) {
        rightWidth = maxOf(capsPaint.measureText(capsText), percentPaint.measureText(percentText))
        drawTwoLines(
            canvas,
            x = w - pad,
            centerY = tileMid,
            first = capsText to capsPaint,
            second = percentText to percentPaint,
            gap = tile * 0.04f,
        )
    }

    val budget = captionBarTextBudget(w, pad, tile, rightWidth)
    val namePaint = wordmarkPaint(tile * 0.30f, 255)
    val detailPaint = bodyPaint(tile * 0.27f, 205)
    val detail = (if (visaLens != null) mapShareVisaDetail(visaLens) else mapShareDetail(stats)).asString(context)
    drawTwoLines(
        canvas,
        x = pad + tile + pad * 0.55f,
        centerY = tileMid,
        first = fitToWidth(WORDMARK, namePaint, budget) to namePaint,
        second = fitToWidth(detail, detailPaint, budget) to detailPaint,
        gap = tile * 0.05f,
    )

    drawProgressBar(canvas, 0f, h - m.rule, w, m.rule, stats.percent)
}

/** Opaque, so no map label can show through the footer. */
private const val BAR_FOOTER = 0xFF060A12.toInt()

/**
 * The corner badge: icon, wordmark, the short stat and the legend in a rounded card
 * sized to its own content, for when the map itself is the point and the numbers
 * are a note. Bordered and shadowed so it holds its edge on a pale map.
 */
private fun drawCornerBadge(
    context: Context,
    canvas: Canvas,
    width: Int,
    stats: TravelStats,
    logo: Drawable?,
    legendItems: List<ShareLegendItem>,
) {
    val w = width.toFloat()
    val tile = w * 0.095f

    val namePaint = wordmarkPaint(tile * 0.27f, 215)
    val valuePaint = numberPaint(tile * 0.36f)
    val contentMax = badgeContentMax(w, tile)
    val textMax = (contentMax - tile - tile * 0.32f * 0.75f).coerceAtLeast(0f)
    val nameText = fitToWidth(WORDMARK, namePaint, textMax)
    val valueText = fitToWidth(mapShareStamp(stats).asString(context), valuePaint, textMax)
    val legend = layoutLegend(context, legendItems, tile * 0.2f, contentMax)

    val textWidth = maxOf(namePaint.measureText(nameText), valuePaint.measureText(valueText))
    val m = cornerBadgeMetrics(w, tile, textWidth, legend?.widest ?: 0f, legend?.height ?: 0f)
    val radius = m.height * 0.22f
    canvas.drawRoundRect(
        m.left, m.top, m.left + m.width, m.top + m.height, radius, radius,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(238, 10, 14, 24)
            setShadowLayer(w * 0.012f, 0f, w * 0.004f, Color.argb(120, 0, 0, 0))
        },
    )
    canvas.drawRoundRect(
        m.left, m.top, m.left + m.width, m.top + m.height, radius, radius,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(110, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = (w * 0.0025f).coerceAtLeast(1.5f)
        },
    )

    val tileTop = m.top + m.padIn
    drawLogoTile(canvas, logo, m.left + m.padIn, tileTop, tile)

    drawTwoLines(
        canvas,
        x = m.left + m.padIn + tile + m.padIn * 0.75f,
        centerY = tileTop + tile / 2f,
        first = nameText to namePaint,
        second = valueText to valuePaint,
        gap = tile * 0.06f,
    )
    if (legend != null) drawLegend(canvas, legend, legendItems, m.left + m.padIn, m.legendTop)
}

// --- stats-only card --------------------------------------------------------

/**
 * Fixed size for the stats-only card: there is no source bitmap to size against,
 * since this style carries no map at all, so 1080x1350 (a common share-sheet
 * portrait ratio) stands in for one.
 */
internal const val STATS_CARD_WIDTH = 1080
internal const val STATS_CARD_HEIGHT = 1350

/**
 * A standalone card of just the travel numbers, with no map behind them — for
 * sharing the claim without the geography.
 *
 * Laid out as a header, a hero percentage, a progress bar, three tiles and a
 * footer, flowing down from the top with the footer pinned to the bottom, so a
 * missing nudge or coverage line only changes the whitespace above it.
 */
internal fun mapShareStatsCard(
    context: Context,
    stats: TravelStats,
    logo: Drawable? = null,
    options: ShareOptions = ShareOptions(),
): Bitmap {
    val out = Bitmap.createBitmap(STATS_CARD_WIDTH, STATS_CARD_HEIGHT, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val w = out.width.toFloat()
    val h = out.height.toFloat()
    val pad = w * 0.085f
    val contentRight = w - pad

    canvas.drawColor(BrandInk)
    canvas.drawRect(
        0f, 0f, w, h,
        Paint().apply {
            shader = LinearGradient(0f, 0f, w, h, BrandDeep, BrandInk, Shader.TileMode.CLAMP)
        },
    )
    // A single off-centre glow: it gives the flat slab a light source, and sits
    // top-right where the hero text below it is not competing for contrast.
    canvas.drawRect(
        0f, 0f, w, h * 0.6f,
        Paint().apply {
            shader = RadialGradient(
                w * 0.82f, h * 0.06f, w * 0.85f,
                Color.argb(80, 0x1E, 0x6F, 0xE3), Color.TRANSPARENT, Shader.TileMode.CLAMP,
            )
        },
    )

    val tile = w * 0.10f
    drawLogoTile(canvas, logo, pad, pad, tile)
    val headerPaint = wordmarkPaint(w * 0.033f, 220)
    canvas.drawText(
        WORDMARK,
        pad + tile + w * 0.035f,
        pad + tile / 2f - headerPaint.lineHeight() / 2f - headerPaint.fontMetrics.ascent,
        headerPaint,
    )

    val heroPaint = numberPaint(w * 0.26f)
    val heroSubPaint = bodyPaint(w * 0.048f, 185)
    var cursor = pad + tile + w * 0.10f
    canvas.drawText("${stats.percent}%", pad, cursor - heroPaint.fontMetrics.ascent, heroPaint)
    cursor += heroPaint.lineHeight()
    // "of the world · 26 of 195": the same count form the bar and the badge use.
    val heroSub = context.getString(R.string.share_of_the_world) + " \u00B7 " + shareCountOf(stats).asString(context)
    canvas.drawText(
        fitToWidth(heroSub, heroSubPaint, contentRight - pad),
        pad, cursor - heroSubPaint.fontMetrics.ascent, heroSubPaint,
    )
    cursor += heroSubPaint.lineHeight() + w * 0.055f

    val barHeight = w * 0.018f
    drawProgressBar(canvas, pad, cursor, contentRight, barHeight, stats.percent)
    cursor += barHeight + w * 0.06f

    val tiles = shareStatTiles(stats, options.showWant)
    val gap = w * 0.025f
    val tileWidth = (contentRight - pad - gap * (tiles.size - 1)) / tiles.size
    val tileHeight = w * 0.185f
    val tileFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(20, 255, 255, 255) }
    val tileStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(30, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = w * 0.0018f
    }
    val valuePaint = numberPaint(w * 0.075f).apply { textAlign = Paint.Align.CENTER }
    tiles.forEachIndexed { index, (value, label) ->
        val left = pad + index * (tileWidth + gap)
        val radius = w * 0.035f
        canvas.drawRoundRect(left, cursor, left + tileWidth, cursor + tileHeight, radius, radius, tileFill)
        canvas.drawRoundRect(left, cursor, left + tileWidth, cursor + tileHeight, radius, radius, tileStroke)
        // A fresh paint per tile: a long translated label shrinks, and must not
        // drag its neighbours' size down with it.
        val labelPaint = wordmarkPaint(w * 0.026f, 155).apply { textAlign = Paint.Align.CENTER }
        val labelText = fitToWidth(label.asString(context), labelPaint, tileWidth - w * 0.03f)
        drawTwoLines(
            canvas,
            x = left + tileWidth / 2f + labelPaint.letterSpacingNudge(),
            centerY = cursor + tileHeight / 2f,
            first = value to valuePaint,
            second = labelText to labelPaint,
            gap = w * 0.008f,
        )
    }

    val footer = listOfNotNull(stats.nudgeText, stats.coverageText).map { it.asString(context) }
    val footerPaint = bodyPaint(w * 0.034f, 155)
    val urlPaint = bodyPaint(w * 0.027f, 120)
    val lineGap = footerPaint.lineHeight() * 1.25f
    val fm = statsFooterMetrics(w, h, pad, lineGap, footer.size, urlPaint.lineHeight())
    if (footer.isNotEmpty()) {
        canvas.drawLine(
            pad, fm.separatorY, contentRight, fm.separatorY,
            Paint().apply { color = Color.argb(28, 255, 255, 255) },
        )
        val footerSize = footerPaint.textSize
        footer.forEachIndexed { index, line ->
            footerPaint.textSize = footerSize
            // A long coverage line at 100% (or a long nudge) must not run off the
            // card: shrink first, then cut with an ellipsis as the last resort.
            val fitted = fitToWidth(line, footerPaint, contentRight - pad)
            canvas.drawText(
                fitted,
                pad,
                fm.linesTop + lineGap * index - footerPaint.fontMetrics.ascent,
                footerPaint,
            )
        }
    }
    canvas.drawText(
        fitToWidth(SHARE_PROJECT_URL, urlPaint, contentRight - pad),
        pad, fm.urlTop - urlPaint.fontMetrics.ascent, urlPaint,
    )

    return out
}

// --- sharing ----------------------------------------------------------------

/**
 * The launcher icon, for the brand mark every style draws. Null only if the
 * lookup fails; [drawLogoTile] copes.
 */
internal fun appLogo(context: Context): Drawable? =
    ContextCompat.getDrawable(context, R.mipmap.ic_launcher)

/**
 * Renders the card for [style] from the map [snapshot] (ignored by the statistics
 * card), at [scale] of full size. One function for the preview and the real share,
 * so what the sheet shows is what gets sent. Blocking; call off the main thread.
 */
internal fun renderShareCard(
    context: Context,
    snapshot: Bitmap,
    stats: TravelStats,
    style: ShareCardStyle,
    options: ShareOptions,
    info: ShareMapInfo,
    scale: Float = 1f,
): Bitmap {
    val logo = appLogo(context)
    if (style == ShareCardStyle.STATS_ONLY) {
        val card = mapShareStatsCard(context, stats, logo, options)
        if (scale >= 1f) return card
        return Bitmap.createScaledBitmap(card, (card.width * scale).toInt(), (card.height * scale).toInt(), true)
            .also { card.recycle() }
    }
    if (scale >= 1f) return withCaption(context, snapshot, style, stats, logo, options, info)
    val small = Bitmap.createScaledBitmap(
        snapshot, (snapshot.width * scale).toInt().coerceAtLeast(1), (snapshot.height * scale).toInt().coerceAtLeast(1), true,
    )
    return withCaption(context, small, style, stats, logo, options, info).also { if (small !== snapshot) small.recycle() }
}

/** Renders [style] in full and shares it — see [shareBitmap] for the file-write and share-sheet mechanics. */
internal suspend fun shareMapCard(
    context: Context,
    snapshot: Bitmap,
    stats: TravelStats,
    style: ShareCardStyle,
    options: ShareOptions,
    info: ShareMapInfo,
) {
    // Copying and drawing a full-screen bitmap is tens of milliseconds of pure CPU.
    val card = withContext(Dispatchers.Default) { renderShareCard(context, snapshot, stats, style, options, info) }
    try {
        shareBitmap(context, card)
    } finally {
        // A full-screen ARGB_8888 bitmap — several megabytes on a tall phone, and
        // worth handing back rather than waiting for a GC to notice it.
        card.recycle()
    }
}

/**
 * Writes [bitmap] to cacheDir/shared and opens the system share sheet on it.
 * Shared by both the map-snapshot styles and the stats-only card, since neither
 * cares how the bitmap it was handed was built.
 *
 * Named uniquely per call rather than reusing one fixed file: two taps of Share in
 * quick succession, before the first chooser resolves, would otherwise let one
 * write interleave with the other's read.
 *
 * Older files are swept by age rather than all at once. Deleting the whole directory
 * on every share assumed the receiving app had already finished with the previous
 * URI, and Gmail in particular has not: it keeps the content URI in a draft and only
 * reads it when the mail is sent, so the earlier attachment quietly became a
 * zero-byte failure the moment a second share started.
 */
internal suspend fun shareBitmap(context: Context, bitmap: Bitmap, caption: String? = null) {
    val file = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - SHARE_RETENTION_MS
        dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
        val file = File(dir, "beyondborders-map-${System.nanoTime()}.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        file
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TITLE, "Beyond Borders")
        if (caption != null) putExtra(Intent.EXTRA_TEXT, caption)
        // The Sharesheet's image preview reads clipData, not the EXTRA_STREAM
        // extra alone — without it several targets fall back to a generic file
        // icon instead of the actual thumbnail.
        clipData = ClipData.newUri(context.contentResolver, "Beyond Borders", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, null))
}

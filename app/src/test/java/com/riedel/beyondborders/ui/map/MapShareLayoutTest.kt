package com.riedel.beyondborders.ui.map

import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.visa.VisaBand
import com.riedel.beyondborders.ui.UiText
import com.riedel.beyondborders.ui.places.ContinentStat
import com.riedel.beyondborders.ui.places.TravelStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapShareLayoutTest {

    private fun stats(visited: Int = 20, lived: Int = 0, wishlist: Int = 0) = TravelStats(
        visited, lived, wishlist, 195,
        listOf(ContinentStat("Europe", been = visited + lived, total = 50)),
    )

    private val travel = ShareMapInfo(visitedColor = 1, livedColor = 2, wishlistColor = 3)
    private val lens = ShareLens(
        bandCounts = mapOf(VisaBand.VISA_FREE to 90, VisaBand.ETA to 0, VisaBand.VISA_REQUIRED to 40),
        bandColors = VisaBand.entries.associateWith { 100 + it.ordinal },
        noDataCount = 5,
        noDataColor = 999,
    )

    @Test
    fun `the travel legend uses the palette colours and leaves out statuses nothing is marked with`() {
        val items = shareLegendItems(stats(visited = 20, lived = 0, wishlist = 7), travel, ShareOptions())
        assertEquals(
            listOf(
                ShareLegendItem(1, R.string.map_legend_short_visited, 20),
                ShareLegendItem(3, R.string.map_legend_short_wanted, 7),
            ),
            items,
        )
    }

    @Test
    fun `turning the want list off removes only the want entry`() {
        val items = shareLegendItems(stats(lived = 2, wishlist = 7), travel, ShareOptions(showWant = false))
        assertEquals(listOf(1, 2), items.map { it.color })
    }

    @Test
    fun `no legend when it is switched off or a region heatmap is painting the map`() {
        assertTrue(shareLegendItems(stats(), travel, ShareOptions(showLegend = false)).isEmpty())
        assertTrue(shareLegendItems(stats(), travel.copy(regionActive = true), ShareOptions()).isEmpty())
    }

    @Test
    fun `the lens legend lists only bands with places, in band order, then no data`() {
        val items = shareLegendItems(stats(), travel.copy(lens = lens), ShareOptions())
        assertEquals(
            listOf(
                ShareLegendItem(100 + VisaBand.VISA_FREE.ordinal, VisaBand.VISA_FREE.labelRes, 90),
                ShareLegendItem(100 + VisaBand.VISA_REQUIRED.ordinal, VisaBand.VISA_REQUIRED.labelRes, 40),
                ShareLegendItem(999, R.string.visa_band_no_data, 5),
            ),
            items,
        )
    }

    @Test
    fun `the visa caption counts the visa-free band`() {
        assertEquals(UiText.Plural(R.plurals.share_visa_free, 90, 90), mapShareVisaDetail(lens))
    }

    @Test
    fun `every template says the count in the same of form`() {
        assertEquals(UiText.Res(R.string.share_stat_of, 20, 195), shareCountOf(stats()))
        assertEquals(UiText.Res(R.string.share_stamp, 10, 20, 195), mapShareStamp(stats()))
    }

    @Test
    fun `the stat tiles drop the wish list tile when it is switched off and nothing is lived`() {
        assertEquals(2, shareStatTiles(stats(wishlist = 4), showWant = false).size)
        assertEquals(3, shareStatTiles(stats(lived = 1, wishlist = 4), showWant = false).size)
        assertEquals(3, shareStatTiles(stats(wishlist = 4), showWant = true).size)
    }

    @Test
    fun `legend rows wrap greedily and keep every item exactly once`() {
        val widths = listOf(100f, 100f, 100f, 100f, 100f)
        val rows = legendRows(widths, maxWidth = 320f, gap = 10f)
        assertEquals(listOf(listOf(0, 1, 2), listOf(3, 4)), rows)
        rows.forEach { row ->
            assertTrue(row.sumOf { widths[it].toDouble() } + 10.0 * (row.size - 1) <= 320.0)
        }
    }

    @Test
    fun `an item wider than the row sits alone instead of being dropped`() {
        assertEquals(listOf(listOf(0), listOf(1)), legendRows(listOf(500f, 50f), maxWidth = 300f, gap = 10f))
    }

    @Test
    fun `the caption bar footer stays inside the bitmap and ends where the bitmap ends`() {
        listOf(0f, 60f, 180f).forEach { legendHeight ->
            val m = captionBarMetrics(1080f, 2200f, legendHeight)
            assertTrue(m.footerTop >= 0f)
            assertTrue(m.footerTop < m.legendTop || legendHeight == 0f)
            assertEquals(2200f, m.tileTop + m.tile + m.pad + m.rule, 0.01f)
            assertTrue("legend sits above the logo row", m.legendTop + legendHeight <= m.tileTop)
            assertTrue("logo row is inside the footer", m.tileTop >= m.footerTop)
        }
    }

    @Test
    fun `a legend makes the footer taller and a bigger legend taller still`() {
        val none = captionBarMetrics(1080f, 2200f, 0f).footerTop
        val one = captionBarMetrics(1080f, 2200f, 40f).footerTop
        val two = captionBarMetrics(1080f, 2200f, 90f).footerTop
        assertTrue(none > one && one > two)
    }

    @Test
    fun `the caption bar's text never gets a negative budget and fits beside the right figure`() {
        val w = 1080f
        val budget = captionBarTextBudget(w, pad = 59f, tile = 124f, rightWidth = 200f)
        assertTrue(budget > 0f)
        assertTrue(59f + 124f + 59f * 0.55f + budget + 59f + 200f <= w)
        assertEquals(0f, captionBarTextBudget(300f, 59f, 124f, 900f), 0f)
    }

    @Test
    fun `the corner badge never leaves the bitmap however wide its content`() {
        val w = 1080f
        val tile = w * 0.095f
        val m = cornerBadgeMetrics(w, tile, textWidth = 5000f, legendWidth = 6000f, legendHeight = 80f)
        assertTrue(m.left + m.width <= w - m.left)
        assertTrue(m.top + m.height <= 2200f)
        assertTrue(m.legendTop + 80f <= m.top + m.height)
    }

    @Test
    fun `the badge grows to hold a legend and its content area leaves room for the padding`() {
        val w = 1080f
        val tile = w * 0.095f
        val plain = cornerBadgeMetrics(w, tile, 300f, 0f, 0f)
        val withLegend = cornerBadgeMetrics(w, tile, 300f, 480f, 60f)
        assertTrue(withLegend.height > plain.height)
        assertTrue(withLegend.width >= plain.width)
        assertTrue(badgeContentMax(w, tile) + 2 * withLegend.padIn + 2 * withLegend.left <= w + 0.01f)
    }

    @Test
    fun `the stats card footer keeps the url on the card and the coverage lines above it`() {
        listOf(0, 1, 2).forEach { lines ->
            val m = statsFooterMetrics(1080f, 1350f, 92f, 57f, lines, 36f)
            assertTrue(m.urlTop + 36f <= 1350f)
            assertTrue(m.linesTop + 57f * lines <= m.urlTop)
            assertTrue(m.separatorY < m.linesTop)
        }
    }

    @Test
    fun `the preview is scaled down to its longest side and never up`() {
        assertEquals(0.5f, previewScale(ShareCardStyle.BAR, 1080, 1800, maxLongSide = 900), 0.0001f)
        assertEquals(1f, previewScale(ShareCardStyle.BAR, 400, 300, maxLongSide = 900), 0f)
        // The stats card ignores the snapshot's size: it is always 1080x1350.
        assertEquals(900f / 1350f, previewScale(ShareCardStyle.STATS_ONLY, 10, 10), 0.0001f)
    }

    @Test
    fun `the visa style is offered only while the lens is on, and is the default then`() {
        assertFalse(shareStyleAvailable(ShareCardStyle.VISA, lensOn = false))
        assertTrue(shareStyleAvailable(ShareCardStyle.VISA, lensOn = true))
        assertTrue(ShareCardStyle.entries.filter { it != ShareCardStyle.VISA }.all { shareStyleAvailable(it, false) })
        assertEquals(ShareCardStyle.VISA, defaultShareStyle(true))
        assertEquals(ShareCardStyle.BAR, defaultShareStyle(false))
    }

    @Test
    fun `on a short landscape bitmap the legend is dropped rather than overlapping or leaving the bitmap`() {
        val m = captionBarMetrics(1200f, 330f, legendHeight = 200f)
        assertEquals(0f, m.legendHeight, 0f)
        assertTrue(m.footerTop >= 0f)
        assertTrue(m.tileTop >= m.footerTop)
        assertTrue(m.legendTop <= m.tileTop)
        assertTrue(m.tileTop + m.tile <= 330f + 0.01f || m.footerTop == 0f)
    }

    @Test
    fun `a map bitmap taken without the wish list never gets a want legend entry, whatever the switch says`() {
        val chosen = ShareOptions(showWant = true)
        assertFalse(effectiveShareOptions(ShareCardStyle.BAR, chosen, bitmapHidesWant = true).showWant)
        assertTrue(effectiveShareOptions(ShareCardStyle.STAMP, chosen, bitmapHidesWant = false).showWant)
        assertFalse(effectiveShareOptions(ShareCardStyle.VISA, chosen, bitmapHidesWant = true).showWant)
    }

    @Test
    fun `the statistics card follows the switch because it has no map pixels`() {
        assertTrue(effectiveShareOptions(ShareCardStyle.STATS_ONLY, ShareOptions(showWant = true), true).showWant)
        assertFalse(effectiveShareOptions(ShareCardStyle.STATS_ONLY, ShareOptions(showWant = false), false).showWant)
    }

    @Test
    fun `a snapshot waits for a frame started after the change and then idle, once`() {
        val gate = SnapshotGate()
        assertFalse("idle from before the change must not capture", gate.onIdle())
        gate.onFrameStart()
        assertTrue(gate.onIdle())
        assertFalse(gate.onIdle())
        assertFalse(gate.onTimeout())
    }

    @Test
    fun `the timeout captures on a map that never reports a frame, but only once`() {
        val gate = SnapshotGate()
        assertTrue(gate.onTimeout())
        gate.onFrameStart()
        assertFalse(gate.onIdle())
    }

    @Test
    fun `the want switch is off for the statistics card once something is lived, and for lens styles`() {
        assertFalse(wantSwitchEnabled(ShareCardStyle.STATS_ONLY, false, stats(lived = 2)))
        assertTrue(wantSwitchEnabled(ShareCardStyle.STATS_ONLY, true, stats(lived = 0)))
        assertTrue(wantSwitchEnabled(ShareCardStyle.BAR, false, stats()))
        assertFalse(wantSwitchEnabled(ShareCardStyle.BAR, true, stats()))
        assertFalse(wantSwitchEnabled(ShareCardStyle.VISA, true, stats()))
    }

    @Test
    fun `a failed re-snapshot reverts the switch instead of asking again`() {
        val bar = ShareCardStyle.BAR
        // Switch off, bitmap still shows the wishlist, nothing tried yet: ask once.
        assertEquals(WantResnap.SNAPSHOT, wantResnapAction(bar, false, showWant = false, wantHidden = false, attempted = null))
        // The attempt ended and the bitmap did not change: revert, never retry.
        assertEquals(WantResnap.REVERT, wantResnapAction(bar, false, showWant = false, wantHidden = false, attempted = false))
        // While it runs, and once it succeeded, nothing to do.
        assertEquals(WantResnap.NONE, wantResnapAction(bar, true, false, false, false))
        assertEquals(WantResnap.NONE, wantResnapAction(bar, false, false, true, false))
        // The statistics card never re-snapshots.
        assertEquals(WantResnap.NONE, wantResnapAction(ShareCardStyle.STATS_ONLY, false, false, false, null))
    }

    @Test
    fun `switching off and straight back on waits for the restore frame before the second capture`() {
        // First snapshot hides the layer: waits, and leaves its restore undrawn.
        assertTrue(snapshotNeedsWait(hidesLayer = true, msSinceRestore = null))
        // The second one hides nothing but must still wait for that restore to render.
        assertTrue(snapshotNeedsWait(hidesLayer = false, msSinceRestore = 200L))
        // With nothing outstanding a plain snapshot captures at once.
        assertFalse(snapshotNeedsWait(hidesLayer = false, msSinceRestore = null))
        // And the wait itself is the gate: idle from before the restore does not count.
        val gate = SnapshotGate()
        assertFalse(gate.onIdle())
        gate.onFrameStart()
        assertTrue(gate.onIdle())
    }

    @Test
    fun `after a reverted failure the next toggle is a fresh attempt, not an immediate revert`() {
        val bar = ShareCardStyle.BAR
        var attempted: Boolean? = null
        var a = wantResnapAction(bar, false, false, false, attempted)
        assertEquals(WantResnap.SNAPSHOT, a)
        attempted = nextAttempted(a, attempted, showWant = false)
        a = wantResnapAction(bar, false, false, false, attempted)
        assertEquals(WantResnap.REVERT, a)
        attempted = nextAttempted(a, attempted, showWant = false)
        assertEquals(null, attempted)
        // The user taps off again.
        assertEquals(WantResnap.SNAPSHOT, wantResnapAction(bar, false, false, false, attempted))
    }

    @Test
    fun `the held twin is used when present and a missing twin falls back to a re-snapshot`() {
        assertEquals("shown", pickWantVariant(true, "shown", null))
        assertEquals("hidden", pickWantVariant(false, "shown", "hidden"))
        assertEquals(null, pickWantVariant(false, "shown", null))
    }

    @Test
    fun `a twin capture is only made when a wish list is painted on a plain travel map`() {
        assertTrue(wantVariantNeeded(stats(wishlist = 3), travel))
        assertFalse(wantVariantNeeded(stats(wishlist = 0), travel))
        assertFalse(wantVariantNeeded(stats(wishlist = 3), travel.copy(lens = lens)))
        assertFalse(wantVariantNeeded(stats(wishlist = 3), travel.copy(regionActive = true)))
    }

    @Test
    fun `the twin capture right after the first goes through the wait gate because it hides the layer`() {
        assertTrue(snapshotNeedsWait(hidesLayer = true, msSinceRestore = null))
        // ...and a re-snapshot after the twin (fallback path) still waits for its restore.
        assertTrue(snapshotNeedsWait(hidesLayer = false, msSinceRestore = 200L))
    }

    @Test
    fun `a share tap long after the last restore does not wait for a frame on an idle map`() {
        assertFalse(snapshotNeedsWait(hidesLayer = false, msSinceRestore = 60_000L))
        assertFalse(snapshotNeedsWait(hidesLayer = false, msSinceRestore = null))
    }

    @Test
    fun `the twin captured right after the first needs a frame that began after the change`() {
        assertEquals(2, snapshotFramesRequired(msSinceLastSnapshot = 30L))
        assertEquals(1, snapshotFramesRequired(msSinceLastSnapshot = null))
        assertEquals(1, snapshotFramesRequired(msSinceLastSnapshot = 30_000L))
        // The first snapshot's own in-flight frame (start + idle) must not release the twin.
        val gate = SnapshotGate(framesRequired = 2)
        gate.onFrameStart()
        assertFalse(gate.onIdle())
        gate.onFrameStart()
        assertTrue(gate.onIdle())
    }

    @Test
    fun `with the wish list off the hidden twin is the bitmap picked and the legend drops the want entry`() {
        val withWish = stats(visited = 4, wishlist = 3)
        assertTrue(wantVariantNeeded(withWish, travel))
        val picked = pickWantVariant(show = false, shown = "shown", hidden = "hidden")
        assertEquals("hidden", picked)
        // Pixels (hidden twin) and legend agree: the bitmap's state decides the options.
        val options = effectiveShareOptions(ShareCardStyle.BAR, ShareOptions(showWant = false), bitmapHidesWant = true)
        assertFalse(shareLegendItems(withWish, travel, options).any { it.labelRes == R.string.map_legend_short_wanted })
        // And with the switch back on the shown bitmap and the want entry return together.
        assertEquals("shown", pickWantVariant(show = true, shown = "shown", hidden = "hidden"))
        val on = effectiveShareOptions(ShareCardStyle.BAR, ShareOptions(showWant = true), bitmapHidesWant = false)
        assertTrue(shareLegendItems(withWish, travel, on).any { it.labelRes == R.string.map_legend_short_wanted })
    }
}

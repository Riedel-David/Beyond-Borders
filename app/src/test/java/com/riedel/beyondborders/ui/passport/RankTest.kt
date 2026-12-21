package com.riedel.beyondborders.ui.passport

import com.riedel.beyondborders.R
import com.riedel.beyondborders.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RankTest {
    private fun rank(id: Int) = UiText.Res(id)

    @Test
    fun `nobody visited is a Newcomer five away from Wanderer`() {
        assertEquals(RankInfo(rank(R.string.rank_newcomer), rank(R.string.rank_wanderer), 5, 0f), rankFor(0))
    }

    @Test
    fun `a threshold itself already counts for that rank`() {
        assertEquals(rank(R.string.rank_wanderer), rankFor(5).title)
        assertEquals(rank(R.string.rank_explorer), rankFor(15).title)
        assertEquals(rank(R.string.rank_adventurer), rankFor(30).title)
        assertEquals(rank(R.string.rank_globetrotter), rankFor(60).title)
        assertEquals(rank(R.string.rank_world_traveller), rankFor(100).title)
        assertEquals(rank(R.string.rank_legend), rankFor(150).title)
    }

    @Test
    fun `one below a threshold stays on the lower rank with one to go`() {
        assertEquals(RankInfo(rank(R.string.rank_newcomer), rank(R.string.rank_wanderer), 1, 0.8f), rankFor(4))
        assertEquals(RankInfo(rank(R.string.rank_world_traveller), rank(R.string.rank_legend), 1, 0.98f), rankFor(149))
    }

    @Test
    fun `fraction is zero on the first rank with nothing visited`() {
        assertEquals(0f, rankFor(0).fraction, 0f)
    }

    @Test
    fun `fraction is the share of the way between the current and next threshold`() {
        assertEquals(0.5f, rankFor(10).fraction, 1e-6f) // Wanderer 5 -> Explorer 15
        assertEquals(0.5f, rankFor(45).fraction, 1e-6f) // Adventurer 30 -> Globetrotter 60
    }

    @Test
    fun `fraction restarts at zero exactly on a threshold`() {
        assertEquals(0f, rankFor(15).fraction, 0f)
        assertEquals(0f, rankFor(100).fraction, 0f)
    }

    @Test
    fun `fraction is full at the top rank`() {
        assertEquals(1f, rankFor(150).fraction, 0f)
        assertEquals(1f, rankFor(200).fraction, 0f)
    }

    @Test
    fun `Legend has no next rank and a closing line`() {
        val r = rankFor(200)
        assertNull(r.next)
        assertNull(r.remaining)
        assertEquals(UiText.Res(R.string.rank_top_reached), r.progressLine)
    }

    @Test
    fun `progress line names the remaining count and the next rank`() {
        assertEquals(
            UiText.Res(R.string.rank_progress, 12, rank(R.string.rank_explorer)),
            rankFor(3).copy(next = rank(R.string.rank_explorer), remaining = 12).progressLine,
        )
    }

    @Test
    fun `group progress counts unlocked and total per group`() {
        fun a(id: String, p: Int, g: AchievementGroup) = Achievement(id, UiText.Plain(id), UiText.Plain(""), p, 1, g)
        val m = groupProgress(
            listOf(
                a("a", 1, AchievementGroup.REGIONS), a("b", 0, AchievementGroup.REGIONS),
                a("c", 1, AchievementGroup.TINY),
            ),
        )
        assertEquals(1 to 2, m[AchievementGroup.REGIONS])
        assertEquals(1 to 1, m[AchievementGroup.TINY])
        assertNull(m[AchievementGroup.COUNTS])
    }
}

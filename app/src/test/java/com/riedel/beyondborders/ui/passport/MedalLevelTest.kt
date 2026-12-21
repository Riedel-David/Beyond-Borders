package com.riedel.beyondborders.ui.passport

import com.riedel.beyondborders.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Test

class MedalLevelTest {
    private fun badge(id: String, target: Int) =
        Achievement(id, UiText.Plain("t"), UiText.Plain("d"), target, target, AchievementGroup.COUNTS)

    private fun level(id: String, target: Int) = medalLevel(badge(id, target))

    @Test
    fun `count badges climb from bronze to platinum`() {
        val expected = mapOf(1 to 0, 10 to 1, 25 to 1, 50 to 2, 100 to 2, 150 to 3, 200 to 3)
        for ((n, l) in expected) assertEquals("count_$n", l, level("count_$n", n))
    }

    @Test
    fun `an early collection does not all land on one metal`() {
        val early = setOf(level("count_1", 1), level("count_10", 10), level("continents_touch_3", 3), level("lived_1", 1))
        assertEquals(setOf(0, 1), early)
    }

    @Test
    fun `locked progress reads progress over target and hides for single steps`() {
        fun b(p: Int, t: Int) = Achievement("count_$t", UiText.Plain("t"), UiText.Plain("d"), p, t, AchievementGroup.COUNTS)
        assertEquals("7/10", lockedProgress(b(7, 10)))
        assertEquals("10/10", lockedProgress(b(14, 10)))
        assertEquals(null, lockedProgress(b(0, 1)))
    }

    @Test
    fun `continent touch badges climb to the top medal`() {
        assertEquals(0, level("continents_touch_3", 3))
        assertEquals(2, level("continents_touch_5", 5))
        assertEquals(3, level("continents_touch_7", 7))
    }

    @Test
    fun `curated set tiers go few third all`() {
        for (p in listOf("landlocked", "island")) {
            assertEquals(0, level("${p}_few", 3))
            assertEquals(2, level("${p}_third", 15))
            assertEquals(3, level("${p}_all", 45))
        }
    }

    @Test
    fun `two-step series are plain at the first step and top at the second`() {
        for ((id, top) in listOf("dependencies" to 10, "non_un" to 5, "tiny" to 5, "lived" to 3)) {
            assertEquals(id, 0, level("${id}_1", 1))
            assertEquals(id, 3, level("${id}_$top", top))
        }
    }

    @Test
    fun `one-off badges are level 1 whatever their target`() {
        assertEquals(1, level("giant_1", 1))
        assertEquals(1, level("antarctica", 1))
        assertEquals(1, level("wishlist_10", 10))
        assertEquals(1, level("hemispheres", 4))
        assertEquals(1, level("continent_complete_asia", 48))
        assertEquals(1, level("region_western_europe", 30))
        assertEquals(1, level("group_benelux", 3))
    }

    @Test
    fun `every badge computeAchievements produces has a level in range`() {
        val all = computeAchievements(emptyList(), emptyMap())
        for (a in all) assertEquals(a.id, true, medalLevel(a) in 0..3)
    }
}

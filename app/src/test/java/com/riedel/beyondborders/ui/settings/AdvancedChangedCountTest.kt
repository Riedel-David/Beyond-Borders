package com.riedel.beyondborders.ui.settings

import com.riedel.beyondborders.settings.MapBase
import com.riedel.beyondborders.settings.UnitPreference
import org.junit.Assert.assertEquals
import org.junit.Test

class AdvancedChangedCountTest {
    @Test
    fun `all defaults count zero so the collapsed header stays quiet`() {
        assertEquals(0, advancedChangedCount(true, false, UnitPreference.AUTOMATIC, MapBase.DEFAULT))
    }

    @Test
    fun `haptics off pure black forced units and another background each count once`() {
        assertEquals(1, advancedChangedCount(false, false, UnitPreference.AUTOMATIC, MapBase.DEFAULT))
        assertEquals(1, advancedChangedCount(true, true, UnitPreference.AUTOMATIC, MapBase.DEFAULT))
        assertEquals(1, advancedChangedCount(true, false, UnitPreference.IMPERIAL, MapBase.DEFAULT))
        assertEquals(1, advancedChangedCount(true, false, UnitPreference.AUTOMATIC, MapBase.SAND))
        assertEquals(4, advancedChangedCount(false, true, UnitPreference.METRIC, MapBase.SLATE))
    }
}

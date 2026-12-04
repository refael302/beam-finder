package io.github.refael302.beamfinder.detection.idle

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IdleModelTest {
    @Test
    fun zeroSecondsDisablesSleep() {
        assertEquals(0L, IdleModel.config(0, 50, true).sleepAfterMs)
    }

    @Test
    fun secondsConvertToMilliseconds() {
        assertEquals(10_000L, IdleModel.config(10, 50, true).sleepAfterMs)
        assertEquals(60_000L, IdleModel.config(60, 50, true).sleepAfterMs)
    }

    @Test
    fun higherMotionSensitivityIsStricter() {
        val low = IdleModel.config(10, 0, true)
        val high = IdleModel.config(10, 100, true)
        assertTrue(high.accelStillThreshold < low.accelStillThreshold)
        assertTrue(high.gyroStillThreshold < low.gyroStillThreshold)
        assertTrue(high.wakeThreshold < low.wakeThreshold)
    }

    @Test
    fun motionSensitivityIsClamped() {
        assertEquals(
            IdleModel.config(10, 0, true),
            IdleModel.config(10, -50, true),
        )
        assertEquals(
            IdleModel.config(10, 100, true),
            IdleModel.config(10, 500, true),
        )
    }

    @Test
    fun pocketFlagPassesThrough() {
        assertEquals(false, IdleModel.config(10, 50, false).pocketEnabled)
    }
}

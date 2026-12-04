package io.github.refael302.beamfinder.detection.idle

import io.github.refael302.beamfinder.detection.beep.Clock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IdleStateMachineTest {
    private class FakeClock(var now: Long = 0L) : Clock {
        override fun nowMs(): Long = now
    }

    private val config = IdleConfig(
        sleepAfterMs = 10_000L,
        accelStillThreshold = 0.1f,
        gyroStillThreshold = 0.05f,
        wakeThreshold = 0.5f,
        wakeHoldMs = 400L,
        pocketEnabled = true,
        pocketHoldMs = 3_000L,
        pocketMaxLux = 5f,
    )

    private val rest = MotionSample(0f, 0f, 9.8f, 0f)
    private val tilted = MotionSample(0f, 3f, 9.5f, 0f)

    /** Feeds [sample] every 100 ms for [durationMs], advancing the clock. */
    private fun feed(sm: IdleStateMachine, clock: FakeClock, sample: MotionSample, durationMs: Long) {
        val end = clock.now + durationMs
        while (clock.now < end) {
            sm.onMotion(sample)
            clock.now += 100L
        }
    }

    @Test
    fun staysActiveBeforeSleepTimeout() {
        val clock = FakeClock()
        val sm = IdleStateMachine(config, clock)
        feed(sm, clock, rest, 9_000L)
        assertFalse(sm.isIdle)
    }

    @Test
    fun sleepsAfterStillTimeout() {
        val clock = FakeClock()
        val sm = IdleStateMachine(config, clock)
        feed(sm, clock, rest, 11_000L)
        assertTrue(sm.isIdle)
        assertEquals(IdleReason.Still, sm.reason)
    }

    @Test
    fun handlingResetsStillTimer() {
        val clock = FakeClock()
        val sm = IdleStateMachine(config, clock)
        feed(sm, clock, rest, 8_000L)
        sm.onMotion(MotionSample(0.5f, 0f, 9.8f, 0f)) // jerk above threshold
        clock.now += 100L
        feed(sm, clock, rest, 9_000L)
        assertFalse(sm.isIdle)
    }

    @Test
    fun gyroRotationCountsAsHandling() {
        val clock = FakeClock()
        val sm = IdleStateMachine(config, clock)
        feed(sm, clock, rest, 8_000L)
        sm.onMotion(MotionSample(0f, 0f, 9.8f, 0.3f))
        clock.now += 100L
        feed(sm, clock, rest, 9_000L)
        assertFalse(sm.isIdle)
    }

    @Test
    fun doesNotSleepWhileBlocked() {
        val clock = FakeClock()
        val sm = IdleStateMachine(config, clock)
        sm.canSleep = false
        feed(sm, clock, rest, 30_000L)
        assertFalse(sm.isIdle)
    }

    @Test
    fun sustainedTiltWakesStillSleep() {
        val clock = FakeClock()
        val sm = IdleStateMachine(config, clock)
        feed(sm, clock, rest, 11_000L)
        assertTrue(sm.isIdle)
        feed(sm, clock, tilted, 600L)
        assertFalse(sm.isIdle)
    }

    @Test
    fun singleSpikeDoesNotWake() {
        val clock = FakeClock()
        val sm = IdleStateMachine(config, clock)
        feed(sm, clock, rest, 11_000L)
        sm.onMotion(tilted)
        clock.now += 100L
        feed(sm, clock, rest, 500L)
        assertTrue(sm.isIdle)
    }

    @Test
    fun doubleTapWakesStillSleep() {
        val clock = FakeClock()
        val sm = IdleStateMachine(config, clock)
        feed(sm, clock, rest, 11_000L)
        sm.onDoubleTap()
        assertFalse(sm.isIdle)
    }

    @Test
    fun pocketSleepsQuicklyWhenNearAndDark() {
        val clock = FakeClock()
        val sm = IdleStateMachine(config, clock)
        sm.onProximity(true)
        sm.onLight(1f)
        clock.now += 3_000L
        sm.onProximity(true)
        assertEquals(IdleReason.Pocket, sm.reason)
    }

    @Test
    fun pocketNotEnteredInBrightLight() {
        val clock = FakeClock()
        val sm = IdleStateMachine(config, clock)
        sm.onProximity(true)
        sm.onLight(300f)
        clock.now += 5_000L
        sm.onProximity(true)
        assertFalse(sm.isIdle)
    }

    @Test
    fun motionDoesNotWakePocketSleep() {
        val clock = FakeClock()
        val sm = IdleStateMachine(config, clock)
        sm.onProximity(true)
        sm.onLight(1f)
        clock.now += 3_000L
        sm.onProximity(true)
        feed(sm, clock, tilted, 2_000L)
        assertEquals(IdleReason.Pocket, sm.reason)
    }

    @Test
    fun leavingPocketWakes() {
        val clock = FakeClock()
        val sm = IdleStateMachine(config, clock)
        sm.onProximity(true)
        sm.onLight(1f)
        clock.now += 3_000L
        sm.onProximity(true)
        sm.onProximity(false)
        assertFalse(sm.isIdle)
    }

    @Test
    fun pocketDisabledNeverSleepsInPocket() {
        val clock = FakeClock()
        val sm = IdleStateMachine(config.copy(pocketEnabled = false), clock)
        sm.onProximity(true)
        sm.onLight(1f)
        clock.now += 10_000L
        sm.onProximity(true)
        assertFalse(sm.isIdle)
    }

    @Test
    fun zeroTimeoutDisablesIdleSleep() {
        val clock = FakeClock()
        val sm = IdleStateMachine(config.copy(sleepAfterMs = 0L), clock)
        feed(sm, clock, rest, 60_000L)
        assertFalse(sm.isIdle)
    }
}

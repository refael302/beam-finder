package io.github.refael302.beamfinder.detection.idle

import io.github.refael302.beamfinder.detection.beep.Clock
import kotlin.math.sqrt

/** One accelerometer reading (m/s², includes gravity) plus the current gyroscope magnitude (rad/s). */
data class MotionSample(
    val ax: Float,
    val ay: Float,
    val az: Float,
    val gyroMagnitude: Float,
)

data class IdleConfig(
    /** Still for this long -> sleep. 0 disables idle sleep entirely. */
    val sleepAfterMs: Long,
    /** Sample-to-sample change in acceleration above this counts as handling. */
    val accelStillThreshold: Float,
    /** Gyroscope magnitude above this counts as handling (rotation). */
    val gyroStillThreshold: Float,
    /** Distance from the rest reading (m/s²) above this counts as a lift or move. */
    val wakeThreshold: Float,
    /** Movement must stay above [wakeThreshold] this long to wake (ignores single spikes). */
    val wakeHoldMs: Long,
    /** Enables pocket detection (proximity near + dark). */
    val pocketEnabled: Boolean,
    /** Proximity near and dark for this long -> sleep immediately, no still timer. */
    val pocketHoldMs: Long,
    /** Ambient light at or below this counts as dark (lux). */
    val pocketMaxLux: Float,
)

enum class IdleReason {
    /** Phone resting: no handling for [IdleConfig.sleepAfterMs]. */
    Still,

    /** Phone in a pocket: proximity near + dark. Wakes only when proximity goes far. */
    Pocket,
}

/**
 * Pure idle-sleep logic for Detect. Feed it sensor events and the caller acts on [isIdle].
 * Motion and proximity never wake a pocket sleep; the phone leaving the pocket (proximity far)
 * or a double-tap does. Double-tap always wakes.
 */
class IdleStateMachine(
    var config: IdleConfig,
    private val clock: Clock,
) {
    /** Why the machine is idle, or null while active. */
    var reason: IdleReason? = null
        private set

    val isIdle: Boolean get() = reason != null

    /**
     * False while a beam is detected, a beep/tone is active, or calibration runs.
     * Blocks entering idle (it does not wake an already idle machine).
     */
    var canSleep: Boolean = true

    private var lastActivityMs = clock.nowMs()
    private var previous: MotionSample? = null
    private var rest: MotionSample? = null
    private var movedSinceMs: Long? = null
    private var nearDarkSinceMs: Long? = null
    private var near = false
    private var lux = Float.POSITIVE_INFINITY

    /** Back to active with fresh timers (Detect became visible). */
    fun reset() {
        reason = null
        lastActivityMs = clock.nowMs()
        previous = null
        rest = null
        movedSinceMs = null
        nearDarkSinceMs = null
    }

    fun onMotion(sample: MotionSample) {
        val now = clock.nowMs()
        val prev = previous
        previous = sample
        if (!sleepEnabled) {
            if (isIdle) wake(now)
            return
        }
        when (reason) {
            null -> {
                val handling = prev == null ||
                    distance(sample, prev) > config.accelStillThreshold ||
                    sample.gyroMagnitude > config.gyroStillThreshold
                if (!canSleep || handling) {
                    lastActivityMs = now
                } else if (now - lastActivityMs >= config.sleepAfterMs) {
                    enter(IdleReason.Still, sample)
                }
            }
            IdleReason.Still -> {
                val base = rest ?: sample
                if (distance(sample, base) > config.wakeThreshold) {
                    val since = movedSinceMs ?: now.also { movedSinceMs = it }
                    if (now - since >= config.wakeHoldMs) wake(now)
                } else {
                    movedSinceMs = null
                }
            }
            // Pocket: motion (walking, pulling out) must not wake; proximity going far does.
            IdleReason.Pocket -> Unit
        }
    }

    fun onProximity(isNear: Boolean) {
        near = isNear
        val now = clock.nowMs()
        if (!isNear && reason == IdleReason.Pocket) {
            wake(now)
            return
        }
        evaluatePocket(now)
    }

    fun onLight(lux: Float) {
        this.lux = lux
        evaluatePocket(clock.nowMs())
    }

    /** Any double-tap on the dimmed screen wakes an idle machine. */
    fun onDoubleTap() {
        if (isIdle) wake(clock.nowMs())
    }

    private val sleepEnabled: Boolean get() = config.sleepAfterMs > 0

    private fun evaluatePocket(now: Long) {
        if (!sleepEnabled || !config.pocketEnabled) return
        val dark = near && lux <= config.pocketMaxLux
        if (!dark) {
            nearDarkSinceMs = null
            return
        }
        val since = nearDarkSinceMs ?: now.also { nearDarkSinceMs = it }
        if (reason != IdleReason.Pocket && canSleep && now - since >= config.pocketHoldMs) {
            enter(IdleReason.Pocket, previous)
        }
    }

    private fun enter(newReason: IdleReason, sample: MotionSample?) {
        reason = newReason
        rest = sample ?: rest
        movedSinceMs = null
    }

    private fun wake(now: Long) {
        reason = null
        lastActivityMs = now
        movedSinceMs = null
        nearDarkSinceMs = null
    }

    private fun distance(a: MotionSample, b: MotionSample): Float {
        val dx = a.ax - b.ax
        val dy = a.ay - b.ay
        val dz = a.az - b.az
        return sqrt(dx * dx + dy * dy + dz * dz)
    }
}

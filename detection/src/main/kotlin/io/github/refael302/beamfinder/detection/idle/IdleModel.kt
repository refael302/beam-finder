package io.github.refael302.beamfinder.detection.idle

/**
 * Maps user idle settings to [IdleConfig] (SSOT for idle thresholds, like [SensitivityModel]).
 * Motion sensitivity 0..100: higher = small movements count (sleeps stricter, wakes sooner).
 * Initial values are estimates; tune on a real device.
 */
object IdleModel {
    const val MIN_MOTION_SENSITIVITY = 0
    const val MAX_MOTION_SENSITIVITY = 100

    private const val ACCEL_STILL_AT_MIN = 0.20f
    private const val ACCEL_STILL_AT_MAX = 0.05f
    private const val GYRO_STILL_AT_MIN = 0.08f
    private const val GYRO_STILL_AT_MAX = 0.02f
    private const val WAKE_AT_MIN = 1.20f
    private const val WAKE_AT_MAX = 0.30f

    private const val WAKE_HOLD_MS = 400L
    private const val POCKET_HOLD_MS = 3_000L
    private const val POCKET_MAX_LUX = 5f

    fun config(sleepSeconds: Int, motionSensitivity: Int, pocketSleep: Boolean): IdleConfig {
        val t = motionSensitivity.coerceIn(MIN_MOTION_SENSITIVITY, MAX_MOTION_SENSITIVITY) /
            MAX_MOTION_SENSITIVITY.toFloat()
        return IdleConfig(
            sleepAfterMs = sleepSeconds.coerceAtLeast(0) * 1_000L,
            accelStillThreshold = lerp(ACCEL_STILL_AT_MIN, ACCEL_STILL_AT_MAX, t),
            gyroStillThreshold = lerp(GYRO_STILL_AT_MIN, GYRO_STILL_AT_MAX, t),
            wakeThreshold = lerp(WAKE_AT_MIN, WAKE_AT_MAX, t),
            wakeHoldMs = WAKE_HOLD_MS,
            pocketEnabled = pocketSleep,
            pocketHoldMs = POCKET_HOLD_MS,
            pocketMaxLux = POCKET_MAX_LUX,
        )
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}

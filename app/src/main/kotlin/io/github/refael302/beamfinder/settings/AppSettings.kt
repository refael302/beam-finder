package io.github.refael302.beamfinder.settings

enum class BeamColor { Red, Green }
enum class BeepStyle { Pulse, Tone, Click }
enum class CameraFacing { Back, Front }
enum class AudioStream { Alarm, Media }

/** Manual exposure bias level; [compensationIndex] is the single level -> camera index mapping. */
enum class ExposureLevel {
    Normal,
    Low,
    VeryLow;

    /** Next level in the Normal -> Low -> VeryLow -> Normal cycle. */
    fun next(): ExposureLevel = entries[(ordinal + 1) % entries.size]

    /** Exposure compensation index for a device range [lower]..[upper] (always inside the range). */
    fun compensationIndex(lower: Int, upper: Int): Int = when (this) {
        Normal -> 0
        Low -> lower / 2 // Int division rounds toward zero
        VeryLow -> lower
    }.coerceIn(lower, upper)
}

/**
 * Single source of truth for user settings. Property defaults here ARE the app defaults;
 * [SettingsRepository] falls back to [Default] for any missing key.
 */
data class AppSettings(
    val beamColor: BeamColor = BeamColor.Red,
    /** 0..100 */
    val sensitivity: Int = 50,
    val beepStyle: BeepStyle = BeepStyle.Pulse,
    val cameraFacing: CameraFacing = CameraFacing.Back,
    /** Legacy DataStore key; dim screen is only started from the Detect button now. */
    val pocketMode: Boolean = false,
    /** Off on fresh install; once the user enables it, the choice is persisted. */
    val vibrate: Boolean = false,
    /**
     * In-app beep gain 0..1. No Settings slider — use the device volume keys for loudness.
     * Kept so existing DataStore values still apply.
     */
    val volume: Float = 1f,
    val audioStream: AudioStream = AudioStream.Alarm,
    val exposureLevel: ExposureLevel = ExposureLevel.VeryLow,
    /** Guide line vertical position, 0..1 of frame height */
    val guideLineY: Float = 0.5f,
    val guideLocked: Boolean = false,
    /** Seconds without handling before Detect sleeps (dims, releases camera). One of [IDLE_SLEEP_OPTIONS]; 0 = off. */
    val idleSleepSeconds: Int = 10,
    /** 0..100: higher = small movements count as handling (sleeps stricter, wakes sooner). */
    val motionSensitivity: Int = 50,
    /** Sleep when the phone is in a pocket (proximity near + dark). Needs idle sleep on. */
    val pocketSleep: Boolean = true,
) {
    /** Clamps all ranged values. */
    fun sanitized(): AppSettings = copy(
        sensitivity = sensitivity.coerceIn(SENSITIVITY_RANGE),
        volume = volume.coerceIn(0f, 1f),
        guideLineY = guideLineY.coerceIn(0f, 1f),
        idleSleepSeconds = if (idleSleepSeconds in IDLE_SLEEP_OPTIONS) idleSleepSeconds else Default.idleSleepSeconds,
        motionSensitivity = motionSensitivity.coerceIn(MOTION_SENSITIVITY_RANGE),
    )

    companion object {
        val Default = AppSettings()
        val SENSITIVITY_RANGE = 0..100
        val MOTION_SENSITIVITY_RANGE = 0..100
        /** Idle sleep choices in seconds; 0 turns idle sleep off. */
        val IDLE_SLEEP_OPTIONS = listOf(0, 10, 20, 30, 60)
    }
}

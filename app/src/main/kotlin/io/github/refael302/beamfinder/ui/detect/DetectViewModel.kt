package io.github.refael302.beamfinder.ui.detect

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.refael302.beamfinder.audio.BeepEngine
import io.github.refael302.beamfinder.camera.CameraTuning
import io.github.refael302.beamfinder.camera.LaserAnalyzer
import io.github.refael302.beamfinder.detection.pipeline.DetectionResult
import io.github.refael302.beamfinder.detection.pipeline.IntensityPipeline
import io.github.refael302.beamfinder.detection.beep.Clock
import io.github.refael302.beamfinder.detection.idle.IdleModel
import io.github.refael302.beamfinder.detection.idle.IdleStateMachine
import io.github.refael302.beamfinder.detection.idle.MotionSample
import io.github.refael302.beamfinder.detection.scoring.BeamHue
import io.github.refael302.beamfinder.detection.sensitivity.AutoSensitivityTuner
import io.github.refael302.beamfinder.detection.sensitivity.SensitivityModel
import io.github.refael302.beamfinder.sensors.MotionMonitor
import io.github.refael302.beamfinder.settings.AppSettings
import io.github.refael302.beamfinder.settings.BeamColor
import io.github.refael302.beamfinder.settings.CameraFacing
import io.github.refael302.beamfinder.settings.SettingsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.ln

/** Which bottom control panel is expanded on Detect (one at a time). */
enum class DetectControlPanel {
    Sensitivity,
    Actions,
    Advanced,
}

/** Session-only Detect UI state (not persisted). */
data class DetectSessionState(
    val linearZoom: Float = 0f,
    val pocketActive: Boolean = false,
    val showDebug: Boolean = false,
    /** Expanded bottom control topic; null when all panels are collapsed. */
    val openPanel: DetectControlPanel? = null,
    /** When true, sensitivity tracks the strongest dazzle in the current auto session. */
    val sensitivityAuto: Boolean = true,
    /** Guide Y while the user is dragging (persisted on release); null when idle. */
    val draggingGuideY: Float? = null,
    /** Idle sleep: camera released, outputs quiet. Screen is dimmed while idle. */
    val idle: Boolean = false,
) {
    /** Screen dim layer is shown (manual pocket dim or idle sleep). */
    val dimmed: Boolean get() = pocketActive || idle
}

class DetectViewModel(
    private val repository: SettingsRepository,
    private val beepEngine: BeepEngine,
    private val motion: MotionMonitor,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = repository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings.Default)

    private val _session = MutableStateFlow(DetectSessionState())
    val session: StateFlow<DetectSessionState> = _session.asStateFlow()

    private val pipeline = IntensityPipeline()
    val analyzer = LaserAnalyzer(pipeline) { result -> beepEngine.submit(result.intensity) }
    val detection: StateFlow<DetectionResult> = analyzer.results

    private val autoSensitivity = AutoSensitivityTuner()

    /** Thresholds for the level meter; read from the detection module (SSOT). */
    val thresholds: StateFlow<SensitivityModel.Thresholds> = settings
        .map { SensitivityModel.thresholds(it.sensitivity) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SensitivityModel.thresholds(AppSettings.Default.sensitivity))

    private var active = false
    /** Cancels the pending auto-lock after the last guide interaction. */
    private var guideAutoLockJob: Job? = null

    /** Idle sleep rules live in :detection; this VM only applies its transitions to the outputs. */
    private val idleMachine = IdleStateMachine(
        config = IdleModel.config(
            AppSettings.Default.idleSleepSeconds,
            AppSettings.Default.motionSensitivity,
            AppSettings.Default.pocketSleep,
        ),
        clock = Clock { SystemClock.elapsedRealtime() },
    )

    private val motionListener = object : MotionMonitor.Listener {
        override fun onMotion(sample: MotionSample) = feedIdle { this.onMotion(sample) }
        override fun onProximity(near: Boolean) = feedIdle { this.onProximity(near) }
        override fun onLight(lux: Float) = feedIdle { this.onLight(lux) }
    }

    init {
        viewModelScope.launch {
            settings.collect { s ->
                // Guide line is visual only; detection scans the full frame.
                analyzer.hue = s.beamColor.toHue()
                pipeline.thresholds = SensitivityModel.thresholds(s.sensitivity)
                beepEngine.configure(s)
                idleMachine.config = IdleModel.config(s.idleSleepSeconds, s.motionSensitivity, s.pocketSleep)
                if (s.guideLocked) {
                    guideAutoLockJob?.cancel()
                    guideAutoLockJob = null
                }
            }
        }
        // Never sleep while a beam is in view, a beep/tone is playing, or calibration runs.
        viewModelScope.launch {
            detection.collect { r ->
                val start = thresholds.value.startThreshold
                idleMachine.canSleep = !r.calibrating && !r.detected && r.intensity < start
            }
        }
        // A different colour or camera invalidates the ambient baseline.
        viewModelScope.launch {
            settings.map { it.beamColor to it.cameraFacing }
                .distinctUntilChanged()
                .collect { pipeline.recalibrate() }
        }
        // Feed auto-sensitivity when that mode is on.
        viewModelScope.launch {
            detection.collect { r ->
                if (_session.value.sensitivityAuto && !r.calibrating) {
                    val next = autoSensitivity.onSample(r.intensity, SystemClock.elapsedRealtime())
                    if (next != null && next != settings.value.sensitivity) {
                        repository.update { it.copy(sensitivity = next) }
                    }
                }
            }
        }
    }

    /** Camera tuning derived from settings + session state (zoom on the locked physical lens). */
    fun cameraTuning(s: AppSettings, session: DetectSessionState) = CameraTuning(
        linearZoom = session.linearZoom,
        exposureLevel = s.exposureLevel,
    )

    /** Detect screen visible with camera permission: start calibration, audio and motion sensing. */
    fun onActive() {
        if (active) return
        active = true
        idleMachine.reset()
        // Leaving Detect while idle must not come back dimmed; the camera rebinds on the flag change.
        _session.update { it.copy(idle = false) }
        resumeOutputs()
        if (idleMachine.config.sleepAfterMs > 0) motion.start(motionListener)
        if (!settings.value.guideLocked) scheduleGuideAutoLock()
    }

    fun onInactive() {
        if (!active) return
        active = false
        guideAutoLockJob?.cancel()
        guideAutoLockJob = null
        autoSensitivity.reset()
        motion.stop()
        idleMachine.reset()
        quietOutputs()
    }

    fun recalibrate() = pipeline.recalibrate()

    /** Beeps and analysis off: shared by leaving Detect and entering idle sleep. */
    private fun quietOutputs() {
        beepEngine.stop()
        analyzer.clear()
    }

    /** Calibration and beeps on: shared by entering Detect and waking from idle sleep. */
    private fun resumeOutputs() {
        pipeline.recalibrate()
        beepEngine.start(viewModelScope)
    }

    /** Applies the idle machine's state to the session and outputs, only on a change. */
    private fun syncIdle() {
        val idleNow = idleMachine.isIdle
        if (_session.value.idle == idleNow) return
        _session.update { it.copy(idle = idleNow) }
        if (idleNow) quietOutputs() else resumeOutputs()
    }

    /** Feeds a sensor event to the idle machine while Detect is visible. */
    private inline fun feedIdle(block: IdleStateMachine.() -> Unit) {
        if (!active) return
        idleMachine.block()
        syncIdle()
    }

    /**
     * Double-tap on the dimmed screen: wakes from idle sleep (manual dim stays as it was),
     * otherwise toggles the manual dim as before.
     */
    fun onDoubleTap() {
        if (idleMachine.isIdle) {
            idleMachine.onDoubleTap()
            syncIdle()
        } else {
            togglePocket()
        }
    }

    fun setLinearZoom(value: Float) = _session.update { it.copy(linearZoom = value.coerceIn(0f, 1f)) }

    /** Pinch: multiplicative [scale] -> additive change on the 0..1 linear zoom. */
    fun zoomBy(scale: Float) {
        if (scale <= 0f) return
        // Clamp per-event scale so a bogus resume/pointer spike can't slam the slider to 0 or 1.
        val clamped = scale.coerceIn(PINCH_SCALE_MIN, PINCH_SCALE_MAX)
        _session.update { it.copy(linearZoom = (it.linearZoom + ln(clamped) * PINCH_SENSITIVITY).coerceIn(0f, 1f)) }
    }

    /** Quick control: Normal -> Low -> Very low -> Normal (persisted; applied to the camera immediately). */
    fun cycleExposureLevel() {
        viewModelScope.launch {
            repository.update { it.copy(exposureLevel = it.exposureLevel.next()) }
        }
    }

    fun toggleDebug() = _session.update { it.copy(showDebug = !it.showDebug) }

    /** Opens [panel], or closes it if it is already open (only one panel at a time). */
    fun toggleControlPanel(panel: DetectControlPanel) = _session.update {
        it.copy(openPanel = if (it.openPanel == panel) null else panel)
    }

    fun toggleSensitivityAuto() {
        _session.update { current ->
            val enabling = !current.sensitivityAuto
            if (enabling) autoSensitivity.reset()
            current.copy(sensitivityAuto = enabling)
        }
    }

    /** Manual slider: persist sensitivity and leave auto mode. */
    fun setSensitivityManual(value: Int) {
        _session.update { it.copy(sensitivityAuto = false) }
        viewModelScope.launch {
            repository.update { it.copy(sensitivity = value.coerceIn(AppSettings.SENSITIVITY_RANGE)) }
        }
    }

    fun setPocket(active: Boolean) = _session.update { it.copy(pocketActive = active) }

    fun togglePocket() = _session.update { it.copy(pocketActive = !it.pocketActive) }

    fun onGuideDrag(y: Float) {
        if (settings.value.guideLocked) return
        guideAutoLockJob?.cancel()
        guideAutoLockJob = null
        val v = y.coerceIn(0f, 1f)
        _session.update { it.copy(draggingGuideY = v) }
    }

    fun onGuideDragEnd() {
        val y = _session.value.draggingGuideY ?: return
        viewModelScope.launch {
            repository.update { it.copy(guideLineY = y) }
            _session.update { it.copy(draggingGuideY = null) }
            scheduleGuideAutoLock()
        }
    }

    fun toggleGuideLock() {
        viewModelScope.launch {
            val locking = !settings.value.guideLocked
            if (locking) {
                guideAutoLockJob?.cancel()
                guideAutoLockJob = null
                // Persist any in-progress drag so locking mid-gesture does not drop the position.
                val y = _session.value.draggingGuideY
                if (y != null) {
                    repository.update { it.copy(guideLineY = y, guideLocked = true) }
                    _session.update { it.copy(draggingGuideY = null) }
                } else {
                    repository.update { it.copy(guideLocked = true) }
                }
            } else {
                repository.update { it.copy(guideLocked = false) }
                scheduleGuideAutoLock()
            }
        }
    }

    /** After [GUIDE_AUTO_LOCK_MS] without dragging, freeze the line so it can't shift by accident. */
    private fun scheduleGuideAutoLock() {
        if (!active) return
        guideAutoLockJob?.cancel()
        guideAutoLockJob = viewModelScope.launch {
            delay(GUIDE_AUTO_LOCK_MS)
            if (active && !settings.value.guideLocked && _session.value.draggingGuideY == null) {
                repository.update { it.copy(guideLocked = true) }
            }
        }
    }

    /** Quick control: Red <-> Green (persisted; the colour change triggers recalibration). */
    fun toggleBeamColor() {
        viewModelScope.launch {
            repository.update {
                it.copy(beamColor = if (it.beamColor == BeamColor.Red) BeamColor.Green else BeamColor.Red)
            }
        }
    }

    /** Quick control: Back <-> Front camera (persisted; DetectScreen rebinds on change). */
    fun toggleCameraFacing() {
        viewModelScope.launch {
            repository.update {
                it.copy(cameraFacing = if (it.cameraFacing == CameraFacing.Back) CameraFacing.Front else CameraFacing.Back)
            }
        }
    }

    override fun onCleared() {
        motion.stop()
        beepEngine.stop()
    }

    private companion object {
        /** Linear-zoom change per unit of ln(pinch scale). */
        const val PINCH_SENSITIVITY = 0.8f
        const val PINCH_SCALE_MIN = 0.5f
        const val PINCH_SCALE_MAX = 2f
        /** Idle time after the last guide drag / unlock before the line locks itself. */
        const val GUIDE_AUTO_LOCK_MS = 10_000L
    }
}

fun BeamColor.toHue(): BeamHue = when (this) {
    BeamColor.Red -> BeamHue.Red
    BeamColor.Green -> BeamHue.Green
}

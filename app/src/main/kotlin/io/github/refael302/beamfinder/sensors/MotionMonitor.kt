package io.github.refael302.beamfinder.sensors

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import io.github.refael302.beamfinder.detection.idle.MotionSample
import kotlin.math.sqrt

/**
 * Wraps [SensorManager] for idle sleep: accelerometer + gyroscope (motion), proximity and light
 * (pocket). Registered only between [start] and [stop] (Detect visible). Callbacks run on the
 * thread that called [start] (the main thread).
 */
class MotionMonitor(private val sensors: SensorManager) {

    interface Listener {
        fun onMotion(sample: MotionSample)
        fun onProximity(near: Boolean)
        fun onLight(lux: Float)
    }

    private val accelerometer: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val proximity: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY)
    private val light: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_LIGHT)

    private var listener: Listener? = null
    private var gyroMagnitude = 0f

    private val callback = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val target = listener ?: return
            when (event.sensor.type) {
                Sensor.TYPE_ACCELEROMETER -> target.onMotion(
                    MotionSample(event.values[0], event.values[1], event.values[2], gyroMagnitude),
                )
                Sensor.TYPE_GYROSCOPE -> {
                    val x = event.values[0]
                    val y = event.values[1]
                    val z = event.values[2]
                    gyroMagnitude = sqrt(x * x + y * y + z * z)
                }
                Sensor.TYPE_PROXIMITY -> {
                    // Most devices report near as 0 and far as the sensor's maximum range.
                    target.onProximity(event.values[0] < event.sensor.maximumRange)
                }
                Sensor.TYPE_LIGHT -> target.onLight(event.values[0])
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    /** Does nothing when the device has no accelerometer (idle sleep then cannot run). */
    fun start(target: Listener) {
        if (accelerometer == null) return
        listener = target
        gyroMagnitude = 0f
        sensors.registerListener(callback, accelerometer, SensorManager.SENSOR_DELAY_UI)
        gyroscope?.let { sensors.registerListener(callback, it, SensorManager.SENSOR_DELAY_UI) }
        proximity?.let { sensors.registerListener(callback, it, SensorManager.SENSOR_DELAY_NORMAL) }
        light?.let { sensors.registerListener(callback, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    fun stop() {
        sensors.unregisterListener(callback)
        listener = null
        gyroMagnitude = 0f
    }
}

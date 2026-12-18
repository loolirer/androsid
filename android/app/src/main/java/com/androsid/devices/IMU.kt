package com.androsid.devices

import android.content.Context
import android.hardware.Sensor as HardwareSensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.util.Log
import com.androsid.bridge.Json
import com.androsid.bridge.TopicOut
import com.androsid.bridge.diagonal
import com.androsid.bridge.flu
import com.androsid.bridge.header
import com.androsid.bridge.obj
import com.androsid.bridge.quaternion
import java.io.File
import kotlin.math.sqrt

class IMU(
    context: Context,
    socket: File,
    private val handler: Handler,
) : TopicOut<SensorEvent>(context, socket, "sensor_msgs/msg/Imu") {

    companion object {
        private const val SENSOR_PERIOD_US = 5000

        // -1 in the first element is the REP-145 for "no orientation estimate here"
        private val NO_ORIENTATION = DoubleArray(9).also { it[0] = -1.0 }

        // TODO: Rough fixed covariances. Replace with values from a stationary Allan
        private const val GYRO_VARIANCE = 4e-4
        private const val ACCEL_VARIANCE = 4e-2
        private const val TILT_VARIANCE = 3e-4
        private const val HEADING_VARIANCE = 3e-2

        private val SQRT_HALF = sqrt(0.5)

        private val TYPES = listOf(
            HardwareSensor.TYPE_ACCELEROMETER,
            HardwareSensor.TYPE_GYROSCOPE,
            HardwareSensor.TYPE_ROTATION_VECTOR,
        )
    }

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var lastAccel: FloatArray? = null
    private var lastOrientation: Pair<Json, DoubleArray>? = null
    private val wxyz = FloatArray(4)

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            when (event.sensor.type) {
                HardwareSensor.TYPE_ACCELEROMETER -> lastAccel = event.values.clone()
                HardwareSensor.TYPE_ROTATION_VECTOR -> lastOrientation = orientation(event.values)
                else -> emit(event)
            }
        }
        override fun onAccuracyChanged(sensor: HardwareSensor?, accuracy: Int) {}
    }

    override fun onStart() {
        for (type in TYPES) {
            val sensor = sensorManager.getDefaultSensor(type)
            if (sensor == null) {
                Log.w(tag, "no sensor of type $type on this device")
                continue
            }
            sensorManager.registerListener(listener, sensor, SENSOR_PERIOD_US, handler)
        }
    }

    override fun onStop() {
        sensorManager.unregisterListener(listener)
    }

    private fun orientation(values: FloatArray): Pair<Json, DoubleArray> {
        SensorManager.getQuaternionFromVector(wxyz, values)
        val (w, x, y, z) = wxyz.map { it.toDouble() }
        val q = quaternion(
            SQRT_HALF * (x - z),
            SQRT_HALF * (w + y),
            SQRT_HALF * (x + z),
            SQRT_HALF * (w - y),
        )
        val headingAccuracy = values.getOrNull(4)?.takeIf { it >= 0f }?.toDouble()
        val headingVariance = headingAccuracy?.let { it * it } ?: HEADING_VARIANCE
        val covariance = doubleArrayOf(
            TILT_VARIANCE, 0.0, 0.0,
            0.0, TILT_VARIANCE, 0.0,
            0.0, 0.0, headingVariance,
        )
        return q to covariance
    }

    override fun read(event: SensorEvent): ByteArray? = lastAccel?.let { accel ->
        val (q, covariance) = lastOrientation ?: (quaternion(0.0, 0.0, 0.0, 1.0) to NO_ORIENTATION)
        obj(
            "header" to header(event.timestamp),
            "orientation" to q,
            "orientation_covariance" to covariance,
            "angular_velocity" to flu(event.values),
            "angular_velocity_covariance" to diagonal(GYRO_VARIANCE),
            "linear_acceleration" to flu(accel),
            "linear_acceleration_covariance" to diagonal(ACCEL_VARIANCE),
        ).line()
    }
}

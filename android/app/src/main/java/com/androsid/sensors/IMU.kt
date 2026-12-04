package com.androsid.sensors

import android.content.Context
import android.hardware.Sensor as HardwareSensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.util.Log
import com.androsid.bridge.diagonal
import com.androsid.bridge.flu
import com.androsid.bridge.header
import com.androsid.bridge.obj
import com.androsid.bridge.quaternion
import java.io.File

class IMU(
    context: Context,
    socket: File,
    private val handler: Handler,
) : Sensor<SensorEvent>(context, socket, "sensor_msgs/msg/Imu") {

    companion object {
        private const val SENSOR_PERIOD_US = 5000

        // -1 in the first element is the REP-145 for "no orientation estimate here"
        private val NO_ORIENTATION = DoubleArray(9).also { it[0] = -1.0 }

        // TODO: Rough fixed covariances. Replace with values from a stationary Allan
        private const val GYRO_VARIANCE = 4e-4
        private const val ACCEL_VARIANCE = 4e-2

        private val TYPES = listOf(
            HardwareSensor.TYPE_ACCELEROMETER,
            HardwareSensor.TYPE_GYROSCOPE,
        )
    }

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var lastAccel: FloatArray? = null

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type == HardwareSensor.TYPE_ACCELEROMETER) {
                lastAccel = event.values.clone()
            } else {
                emit(event)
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

    override fun read(event: SensorEvent): ByteArray? = lastAccel?.let { accel ->
        message(
            obj(
                "header" to header(event.timestamp),
                "orientation" to quaternion(0.0, 0.0, 0.0, 1.0),
                "orientation_covariance" to NO_ORIENTATION,
                "angular_velocity" to flu(event.values),
                "angular_velocity_covariance" to diagonal(GYRO_VARIANCE),
                "linear_acceleration" to flu(accel),
                "linear_acceleration_covariance" to diagonal(ACCEL_VARIANCE),
            )
        )
    }
}

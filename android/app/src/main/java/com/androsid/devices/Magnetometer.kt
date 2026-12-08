package com.androsid.devices

import android.content.Context
import android.hardware.Sensor as HardwareSensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.util.Log
import com.androsid.bridge.TopicOut
import com.androsid.bridge.flu
import com.androsid.bridge.header
import com.androsid.bridge.obj
import java.io.File

class Magnetometer(
    context: Context,
    socket: File,
    private val handler: Handler,
) : TopicOut<SensorEvent>(context, socket, "sensor_msgs/msg/MagneticField") {

    companion object {
        private const val SENSOR_PERIOD_US = 10000
        private const val MAG_SCALE = 1e-6f // From uT to T
    }

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) = emit(event)
        override fun onAccuracyChanged(sensor: HardwareSensor?, accuracy: Int) {}
    }

    override fun onStart() {
        val sensor = sensorManager.getDefaultSensor(HardwareSensor.TYPE_MAGNETIC_FIELD)
        if (sensor == null) {
            Log.w(tag, "no magnetometer on this device")
            return
        }
        sensorManager.registerListener(listener, sensor, SENSOR_PERIOD_US, handler)
    }

    override fun onStop() {
        sensorManager.unregisterListener(listener)
    }

    override fun read(event: SensorEvent): ByteArray = obj(
        "header" to header(event.timestamp),
        "magnetic_field" to flu(event.values, MAG_SCALE),
        "magnetic_field_covariance" to DoubleArray(9),
    ).line()
}

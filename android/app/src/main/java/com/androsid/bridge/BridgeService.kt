package com.androsid.bridge

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import com.androsid.ForegroundService
import com.androsid.devices.Battery
import com.androsid.devices.Camera
import com.androsid.devices.GPS
import com.androsid.devices.IMU
import com.androsid.devices.Magnetometer
import com.androsid.devices.Torch
import com.androsid.environment.ProotLauncher
import java.io.File

class BridgeService : ForegroundService(
    channelId = "androsid_stream",
    channelName = "androsid stream",
    notificationId = 1,
    initialText = "Androsid bridge active",
) {

    private var endpoints: List<Endpoint> = emptyList()
    private var camera: Camera? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var deviceThread: HandlerThread? = null

    private val socketDir by lazy { File(filesDir, ProotLauncher.SOCKET_DIR) }

    private fun socket(name: String) = File(socketDir, "$name.sock")

    override fun onCreate() {
        super.onCreate()

        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "androsid::stream")
            .apply { acquire() }

        val thread = HandlerThread("androsid-devices").also { it.start() }
        deviceThread = thread
        val handler = Handler(thread.looper)

        val camera = Camera(this, socketDir, this).also { this.camera = it }
        endpoints = listOf(
            IMU(this, socket("imu"), handler),
            Magnetometer(this, socket("mag"), handler),
            GPS(this, socket("gps"), handler),
            Battery(this, socket("battery"), handler),
            Torch(this, socket("torch"), camera::boundCameras),
        )

        endpoints.forEach { it.start() }
        camera.start()
    }

    override fun onDestroy() {
        camera?.stop()
        endpoints.forEach { it.stop() }
        deviceThread?.quitSafely()
        deviceThread = null
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }
}

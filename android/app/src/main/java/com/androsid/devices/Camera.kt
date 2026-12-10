package com.androsid.devices

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.util.Log
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

class Camera(
    private val context: Context,
    private val socketDir: File,
    private val lifecycleOwner: LifecycleOwner,
) {

    companion object {
        private const val TAG = "Camera"
    }

    private val mainExecutor = ContextCompat.getMainExecutor(context)

    private var started = false
    private var cameraProvider: ProcessCameraProvider? = null
    private var streams: List<CameraStream> = emptyList()
    private var owner: CameraStream? = null

    suspend fun start() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "${Manifest.permission.CAMERA} not granted, $TAG disabled")
            return
        }
        started = true

        try {
            val provider = ProcessCameraProvider.awaitInstance(context)
            if (!started) return
            cameraProvider = provider
            streams = createStreams(provider.availableCameraInfos)
            Log.i(TAG, "cameras available: ${streams.map { it.name }}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "failed to start cameras", e)
        }
    }

    fun stop() {
        if (!started) return
        started = false
        owner = null
        cameraProvider?.unbindAll()
        streams.forEach { it.stop() }
        streams = emptyList()
    }

    private fun createStreams(infos: List<CameraInfo>): List<CameraStream> {
        val counts = mutableMapOf<String, Int>()
        return infos
            .sortedWith(compareBy({ cameraIdOf(it).toIntOrNull() ?: Int.MAX_VALUE }, { cameraIdOf(it) }))
            .map { info ->
                val facing = facingName(info)
                val index = counts.getOrDefault(facing, 0).also { counts[facing] = it + 1 }
                val name = "${facing}_$index"
                CameraStream(
                    context,
                    File(socketDir, "camera_$name.sock"),
                    name,
                    info.cameraSelector,
                    onClaim = { stream -> mainExecutor.execute { claim(stream) } },
                    onRelease = { stream -> mainExecutor.execute { release(stream) } },
                ).also { it.start() }
            }
    }

    private fun claim(stream: CameraStream) {
        val provider = cameraProvider ?: return
        if (!started || owner === stream || !stream.connected) return

        val previous = owner
        owner = stream
        previous?.disconnect()

        try {
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, stream.selector, stream.imageAnalysis)
            Log.i(TAG, "camera '${stream.name}' in use")
        } catch (e: Exception) {
            Log.e(TAG, "failed to bind camera '${stream.name}'", e)
            owner = null
            stream.disconnect()
        }
    }

    private fun release(stream: CameraStream) {
        if (owner !== stream) return
        owner = null
        cameraProvider?.unbindAll()
        Log.i(TAG, "camera '${stream.name}' released")
    }

    private fun facingName(info: CameraInfo): String =
        when (characteristic(info, CameraCharacteristics.LENS_FACING)) {
            CameraCharacteristics.LENS_FACING_FRONT -> "front"
            CameraCharacteristics.LENS_FACING_BACK -> "rear"
            else -> "external"
        }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun cameraIdOf(info: CameraInfo): String = Camera2CameraInfo.from(info).cameraId

    @OptIn(ExperimentalCamera2Interop::class)
    private fun <T> characteristic(info: CameraInfo, key: CameraCharacteristics.Key<T>): T? {
        return try {
            Camera2CameraInfo.from(info).getCameraCharacteristic(key)
        } catch (e: Exception) {
            Log.w(TAG, "could not read $key", e)
            null
        }
    }
}

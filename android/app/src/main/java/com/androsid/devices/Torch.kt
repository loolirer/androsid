package com.androsid.devices

import android.content.Context
import android.util.Log
import androidx.camera.core.Camera
import com.androsid.bridge.ServiceIn
import org.json.JSONObject
import java.io.File

class Torch(
    context: Context,
    socket: File,
    private val cameras: () -> List<Camera>,
) : ServiceIn(context, socket, "android_interfaces/srv/SetTorch") {

    override fun handle(request: JSONObject) {
        val enabled = request.getBoolean("data")
        val target = cameras().firstOrNull { it.cameraInfo.hasFlashUnit() }
        if (target != null) {
            target.cameraControl.enableTorch(enabled)
            Log.i(tag, "Torch state set to: $enabled")
        } else {
            Log.w(tag, "No camera with flash unit available")
        }
    }
}

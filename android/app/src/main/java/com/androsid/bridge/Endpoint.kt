package com.androsid.bridge

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.File

abstract class Endpoint(
    protected val context: Context,
    socket: File,
    type: String,
) {

    protected val tag: String = javaClass.simpleName

    protected open val permission: String? = null

    protected val server = StreamServer(
        socket,
        obj("type" to type).line(),
        onConnected = { onConnected() },
        onDisconnected = { onDisconnected() },
    )

    private var started = false

    fun start() {
        val p = permission
        if (p != null &&
            ContextCompat.checkSelfPermission(context, p) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(tag, "$p not granted, $tag disabled")
            return
        }
        server.start()
        onStart()
        started = true
    }

    fun stop() {
        if (!started) return
        started = false
        onStop()
        server.stop()
    }

    fun disconnect() = server.disconnect()

    protected open fun onStart() {}

    protected open fun onStop() {}

    protected open fun onConnected() {}

    protected open fun onDisconnected() {}
}

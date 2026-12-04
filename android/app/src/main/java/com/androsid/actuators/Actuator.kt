package com.androsid.actuators

import android.util.Log
import com.androsid.bridge.StreamServer
import com.androsid.bridge.obj
import org.json.JSONObject
import java.io.File

abstract class Actuator(socket: File, type: String) {

    protected val tag: String = javaClass.simpleName

    private val server = StreamServer(socket, obj("type" to type).line()) { line -> onCommand(line) }

    fun start() = server.start()

    fun stop() = server.stop()

    protected abstract fun handle(request: JSONObject)

    private fun onCommand(line: String) {
        try {
            handle(JSONObject(line))
        } catch (e: Exception) {
            Log.e(tag, "Error handling incoming command", e)
        }
    }
}

package com.androsid.bridge

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File

// Handles ROS-shaped service requests from android_in
abstract class ServiceIn(
    context: Context,
    socket: File,
    type: String,
) : Endpoint(context, socket, type) {

    protected abstract fun handle(request: JSONObject)

    final override fun onLine(line: String) {
        try {
            handle(JSONObject(line))
        } catch (e: Exception) {
            Log.e(tag, "Error handling incoming request", e)
        }
    }
}

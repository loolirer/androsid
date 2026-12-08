package com.androsid.bridge

import android.content.Context
import java.io.File

// Streams ROS-shaped messages to android_out
abstract class TopicOut<T>(
    context: Context,
    socket: File,
    type: String,
) : Endpoint(context, socket, type) {

    // Turns one raw event into a wire line, or null when there is nothing to send
    protected abstract fun read(event: T): ByteArray?

    protected fun emit(event: T) {
        if (!server.isConnected()) return
        read(event)?.let(server::sendLine)
    }
}

package com.androsid.bridge

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.concurrent.thread

class StreamServer(
    private val socketFile: File,
    private val type: ByteArray,
    private val onConnected: () -> Unit = {},
    private val onDisconnected: () -> Unit = {},
) {

    companion object {
        private const val TAG = "StreamServer"
        private const val RETRY_DELAY_MS = 1000L
    }

    private val name = socketFile.name
    private val typeFile = File(socketFile.path + ".type")

    private class Client(val socket: LocalSocket) {
        val out: OutputStream = socket.outputStream
    }

    @Volatile private var client: Client? = null
    @Volatile private var server: LocalSocket? = null
    @Volatile private var running = false

    fun start() {
        if (running) return
        running = true
        var acceptor: LocalServerSocket? = try {
            listen()
        } catch (e: Exception) {
            Log.e(TAG, "$name: could not listen", e)
            closeListener()
            null
        }
        thread(name = "androsid-accept-$name", isDaemon = true) {
            while (running) {
                try {
                    val current = acceptor ?: listen()
                    acceptor = null
                    while (running) {
                        val sock = current.accept()
                        if (!running) {
                            sock.close()
                            break
                        }
                        serve(Client(sock))
                    }
                } catch (e: Exception) {
                    if (running) {
                        Log.e(TAG, "$name: accept loop died", e)
                        Thread.sleep(RETRY_DELAY_MS)
                    }
                } finally {
                    closeListener()
                }
            }
        }
    }

    private fun listen(): LocalServerSocket {
        val listener = bindListener()
        server = listener
        val acceptor = LocalServerSocket(listener.fileDescriptor)
        typeFile.writeBytes(type)
        Log.i(TAG, "listening on '${socketFile.absolutePath}'")
        return acceptor
    }

    private fun serve(newClient: Client) {
        val previous = synchronized(this) {
            client.also { client = newClient }
        }
        if (previous != null) {
            Log.i(TAG, "$name: replacing previous client")
            dropClient(previous)
        }
        Log.i(TAG, "$name: client connected")
        if (previous == null) onConnected()

        // Only watches for the client going away
        thread(name = "androsid-reader-$name", isDaemon = true) {
            try {
                val buffer = ByteArray(256)
                while (running && newClient.socket.inputStream.read(buffer) >= 0) Unit
            } catch (e: Exception) {
                if (running) {
                    Log.i(TAG, "$name: client read ended: ${e.message}")
                }
            } finally {
                dropClient(newClient)
            }
        }
    }

    private fun bindListener(): LocalSocket {
        socketFile.parentFile?.mkdirs()
        socketFile.delete()
        return LocalSocket(LocalSocket.SOCKET_STREAM).apply {
            bind(LocalSocketAddress(socketFile.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
        }
    }

    private fun closeListener() {
        server?.let { srv ->
            try { Os.shutdown(srv.fileDescriptor, OsConstants.SHUT_RDWR) } catch (_: Exception) {}
            try { srv.close() } catch (_: Exception) {}
        }
        server = null
    }

    fun stop() {
        running = false
        closeListener()
        typeFile.delete()
        socketFile.delete()
        client?.let { dropClient(it) }
    }

    fun isConnected(): Boolean = client != null

    fun disconnect() {
        client?.let { dropClient(it) }
    }

    fun sendLine(line: ByteArray) {
        val c = client ?: return
        writeTo(c, line)
    }

    private fun writeTo(c: Client, line: ByteArray) {
        try {
            synchronized(c) { c.out.write(line) }
        } catch (e: IOException) {
            Log.i(TAG, "$name: client dropped: ${e.message}")
            dropClient(c)
        }
    }

    private fun dropClient(c: Client) {
        val cleared = synchronized(this) {
            (client === c).also { if (it) client = null }
        }
        try { c.socket.shutdownInput() } catch (_: Exception) {}
        try { c.socket.shutdownOutput() } catch (_: Exception) {}
        try { c.socket.close() } catch (_: Exception) {}
        if (cleared) onDisconnected()
    }
}

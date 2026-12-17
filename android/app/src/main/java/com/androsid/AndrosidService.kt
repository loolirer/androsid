package com.androsid

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.system.Os
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.androsid.bridge.Bridge
import com.androsid.environment.ProotLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class AndrosidService : LifecycleService() {

    companion object {
        private const val TAG = "AndrosidService"
        private const val CHANNEL_ID = "androsid"
        private const val NOTIFICATION_ID = 1
        private val LISTENING_PORT = Regex("""listening on .+ port (\d+)""")

        private const val ROOTFS_ASSET = "rootfs.tar"
        private const val ROOTFS_HASH_ASSET = "rootfs.sha256"
        private const val ROOTFS_DIR = "rootfs"
        private const val ROOTFS_HASH_FILE = "rootfs.sha256"
    }

    private val bridge by lazy { Bridge(this, File(filesDir, ProotLauncher.SOCKET_DIR)) }
    private var boot: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    private val notificationManager by lazy {
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    private val rootfsDir: File get() = File(filesDir, ROOTFS_DIR)

    override fun onCreate() {
        super.onCreate()
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "androsid", NotificationManager.IMPORTANCE_LOW)
        )
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, buildNotification("Starting..."), foregroundTypes()
        )

        // The Wi-Fi firmware drops multicast for groups nothing has joined
        multicastLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createMulticastLock("androsid::dds")
            .apply {
                setReferenceCounted(false)
                acquire()
            }
        Log.i(TAG, "multicast lock acquired, DDS discovery should reach this device")

        boot = lifecycleScope.launch(Dispatchers.IO) { boot() }
    }

    override fun onDestroy() {
        Log.i(TAG, "onDestroy: firing")
        boot?.cancel()
        bridge.stop()
        killDescendantProcesses()
        multicastLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private suspend fun boot() {
        clean()

        updateNotification("Starting sensors...")
        withContext(Dispatchers.Main) { bridge.start() }

        if (!setupRootfs()) {
            updateNotification("Linux environment setup failed")
            return
        }
        currentCoroutineContext().ensureActive()

        val process = try {
            ProotLauncher.launch(
                context = this,
                rootfs = rootfsDir,
                command = listOf("/entrypoint.sh"),
            )
        } catch (e: IOException) {
            Log.e(TAG, "failed to launch the Linux environment", e)
            updateNotification("Linux environment failed to launch")
            return
        }
        watch(process)
    }

    private fun clean() {
        for (name in listOf(ProotLauncher.SOCKET_DIR, ProotLauncher.TMP_DIR, ProotLauncher.SHM_DIR)) {
            File(filesDir, name).listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    private fun setupRootfs(): Boolean {
        val bundled = assets.open(ROOTFS_HASH_ASSET).bufferedReader().use { it.readText().trim() }
        val installed = File(filesDir, ROOTFS_HASH_FILE)
        if (rootfsDir.isDirectory && installed.exists() && installed.readText() == bundled) return true

        updateNotification("Setting up the Linux environment...")
        installed.delete()
        if (rootfsDir.exists() && !run("/system/bin/rm", "-rf", rootfsDir.absolutePath)) return false
        rootfsDir.mkdirs()

        Log.i(TAG, "extracting bundled rootfs into ${rootfsDir.absolutePath}")
        val log = File(cacheDir, "tar.log")
        val tar = ProcessBuilder("/system/bin/tar", "xf", "-", "-C", rootfsDir.absolutePath)
            .redirectErrorStream(true)
            .redirectOutput(log)
            .start()
        try {
            assets.open(ROOTFS_ASSET).use { input ->
                tar.outputStream.use { input.copyTo(it) }
            }
        } catch (e: IOException) {
            Log.e(TAG, "failed to stream the bundled rootfs", e)
        }
        val exitCode = tar.waitFor()
        if (exitCode != 0) {
            Log.e(TAG, "extraction failed (tar exit $exitCode):\n${log.readText()}")
            return false
        }

        installed.writeText(bundled)
        Log.i(TAG, "rootfs extracted successfully")
        return true
    }

    private fun run(vararg command: String): Boolean =
        ProcessBuilder(*command).redirectErrorStream(true).start().waitFor() == 0

    private fun watch(process: Process) {
        Log.i(TAG, "entrypoint starting")
        updateNotification("Linux environment running")
        try {
            process.inputStream.bufferedReader().forEachLine { line ->
                Log.i(TAG, "entrypoint: $line")
                LISTENING_PORT.find(line)?.groupValues?.get(1)?.let { port ->
                    updateNotification("SSH available on port $port")
                }
            }
        } catch (e: IOException) {
            Log.e(TAG, "lost the entrypoint output", e)
        }
        Log.w(TAG, "entrypoint exited with code ${process.waitFor()}")
        updateNotification("Linux environment stopped")
    }

    private fun killDescendantProcesses() {
        Log.i(TAG, "killDescendantProcesses: starting")
        val myUid = android.os.Process.myUid()
        val childrenOf = mutableMapOf<Int, MutableList<Int>>()
        File("/proc").listFiles()?.forEach { procDir ->
            val pid = procDir.name.toIntOrNull() ?: return@forEach
            val ownedByUs = runCatching { Os.stat(procDir.path).st_uid == myUid }.getOrDefault(false)
            if (!ownedByUs) return@forEach
            val ppid = runCatching {
                File(procDir, "status").useLines { lines ->
                    lines.firstOrNull { it.startsWith("PPid:") }
                        ?.removePrefix("PPid:")?.trim()?.toIntOrNull()
                }
            }.getOrNull() ?: return@forEach
            childrenOf.getOrPut(ppid) { mutableListOf() }.add(pid)
        }

        val toKill = mutableListOf<Int>()
        val queue = ArrayDeque<Int>().apply { add(android.os.Process.myPid()) }
        while (queue.isNotEmpty()) {
            val children = childrenOf[queue.removeFirst()].orEmpty()
            toKill += children
            queue += children
        }
        Log.i(TAG, "killDescendantProcesses: discovered $toKill")

        for (pid in toKill.asReversed()) {
            try {
                android.os.Process.sendSignal(pid, android.os.Process.SIGNAL_KILL)
                Log.i(TAG, "killDescendantProcesses: killed $pid")
            } catch (e: Exception) {
                Log.w(TAG, "couldn't kill descendant pid $pid", e)
            }
        }
        Log.i(TAG, "killDescendantProcesses: done")
    }

    private fun foregroundTypes(): Int {
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        if (granted(Manifest.permission.CAMERA)) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        }
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION) ||
            granted(Manifest.permission.ACCESS_COARSE_LOCATION)
        ) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        return types
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun updateNotification(text: String) {
        notificationManager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val tap = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("androsid")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .setContentIntent(tap)
            .build()
    }
}

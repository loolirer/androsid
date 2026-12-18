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
import android.os.FileObserver
import android.system.Os
import android.util.Log
import androidx.annotation.StringRes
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class AndrosidService : LifecycleService() {

    companion object {
        private const val TAG = "AndrosidService"
        private const val CHANNEL_ID = "androsid"
        private const val NOTIFICATION_ID = 1

        private const val ROOTFS_ASSET = "rootfs.tar"
        private const val ROOTFS_HASH_ASSET = "rootfs.sha256"
        private const val ROOTFS_DIR = "rootfs"
        private const val ROOTFS_HASH_FILE = "rootfs.sha256"
        private const val STATUS_FILE = "status"

        private val _status = MutableStateFlow<Status>(Status.Setup(emptyList()))
        val status: StateFlow<Status> = _status.asStateFlow()
    }

    private val bridge by lazy { Bridge(this, File(filesDir, ProotLauncher.SOCKET_DIR)) }
    private var boot: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var statusObserver: FileObserver? = null
    private val steps = mutableListOf<String>()

    private val rootfsDir: File get() = File(filesDir, ROOTFS_DIR)

    override fun onCreate() {
        super.onCreate()
        _status.value = Status.Setup(emptyList())
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "androsid", NotificationManager.IMPORTANCE_MIN)
        )
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), foregroundTypes())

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
        statusObserver?.stopWatching()
        bridge.stop()
        killDescendantProcesses()
        multicastLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private suspend fun boot() {
        clean()

        step(R.string.step_sensors)
        withContext(Dispatchers.Main) { bridge.start() }

        setupRootfs()?.let {
            fail(getString(it))
            return
        }
        currentCoroutineContext().ensureActive()

        step(R.string.step_launch)
        watchStatus()
        val process = try {
            ProotLauncher.launch(
                context = this,
                rootfs = rootfsDir,
                command = listOf("/entrypoint.sh"),
            )
        } catch (e: IOException) {
            Log.e(TAG, "failed to launch the Linux environment", e)
            fail(getString(R.string.fail_launch))
            return
        }
        watch(process)
    }

    private fun clean() {
        val dirs = listOf(ProotLauncher.SOCKET_DIR, ProotLauncher.TMP_DIR, ProotLauncher.SHM_DIR)
        run("/system/bin/rm", "-rf", *dirs.map { File(filesDir, it).absolutePath }.toTypedArray())
    }

    private fun step(@StringRes name: Int) {
        steps += getString(name)
        _status.value = Status.Setup(steps.toList())
    }

    private fun fail(reason: String) {
        Log.e(TAG, reason)
        _status.value = Status.Failed(reason)
    }

    @Suppress("DEPRECATION")
    private fun watchStatus() {
        val dir = File(filesDir, ProotLauncher.SOCKET_DIR).apply { mkdirs() }
        statusObserver = object : FileObserver(dir.absolutePath, MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                if (path == STATUS_FILE) readStatus(File(dir, STATUS_FILE))
            }
        }.apply { startWatching() }
    }

    private fun readStatus(file: File) {
        val lines = try {
            file.readLines()
        } catch (e: IOException) {
            return
        }
        _status.value = Status.Running(
            lines.filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        )
    }

    @StringRes
    private fun setupRootfs(): Int? {
        val bundled = assets.open(ROOTFS_HASH_ASSET).bufferedReader().use { it.readText().trim() }
        val installed = File(filesDir, ROOTFS_HASH_FILE)
        if (rootfsDir.isDirectory && installed.exists() && installed.readText() == bundled) return null

        installed.delete()
        if (rootfsDir.exists()) {
            step(R.string.step_remove)
            if (!run("/system/bin/rm", "-rf", rootfsDir.absolutePath)) return R.string.fail_remove
        }
        rootfsDir.mkdirs()

        step(R.string.step_extract)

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
            val output = log.readText()
            Log.e(TAG, "extraction failed (tar exit $exitCode):\n$output")
            return if ("No space left" in output) R.string.fail_storage else R.string.fail_extract
        }

        installed.writeText(bundled)
        Log.i(TAG, "rootfs extracted successfully")
        return null
    }

    private fun run(vararg command: String): Boolean =
        ProcessBuilder(*command).redirectErrorStream(true).start().waitFor() == 0

    private fun watch(process: Process) {
        Log.i(TAG, "entrypoint starting")
        try {
            process.inputStream.bufferedReader().forEachLine { Log.i(TAG, "entrypoint: $it") }
        } catch (e: IOException) {
            Log.e(TAG, "lost the entrypoint output", e)
        }
        val code = process.waitFor()
        statusObserver?.stopWatching()
        fail(getString(R.string.fail_exited, code))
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

    private fun buildNotification(): Notification {
        val tap = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("androsid")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .setContentIntent(tap)
            .build()
    }
}

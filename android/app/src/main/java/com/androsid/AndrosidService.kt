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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Paths

class AndrosidService : LifecycleService() {

    companion object {
        private const val TAG = "AndrosidService"
        private const val CHANNEL_ID = "androsid"
        private const val NOTIFICATION_ID = 1
        private val LISTENING_PORT = Regex("""listening on .+ port (\d+)""")

        const val ACTION_REPLACE_ROOTFS = "com.androsid.action.REPLACE_ROOTFS"
        const val ACTION_ADD_AUTHORIZED_KEY = "com.androsid.action.ADD_AUTHORIZED_KEY"

        const val INCOMING_DIR = "incoming"
        const val INCOMING_ROOTFS = "rootfs.tar"
        const val INCOMING_KEY_SUFFIX = ".pub"

        private const val CLAIMED_ROOTFS = "rootfs.claimed.tar"
        private const val ROOTFS_DIR = "rootfs"
        private const val ROOTFS_TMP_DIR = "rootfs.tmp"
        private const val ROOTFS_OLD_DIR = "rootfs.old"
    }

    private val events = Channel<String>(Channel.UNLIMITED)
    private val bridge by lazy { Bridge(this, File(filesDir, ProotLauncher.SOCKET_DIR)) }
    private var boot: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    private val notificationManager by lazy {
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    private val rootfsDir: File get() = File(filesDir, ROOTFS_DIR)
    private val incomingDir: File get() = File(filesDir, INCOMING_DIR)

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

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.action?.let { events.trySend(it) }
        return super.onStartCommand(intent, flags, startId)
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

        while (true) {
            val rootfs = prepareRootfs()
            if (rootfs == null) {
                updateNotification("Waiting for a rootfs")
                events.receive()
                continue
            }
            applyKeys(rootfs)
            runEnvironment(rootfs)
        }
    }

    private fun clean() {
        for (name in listOf(ProotLauncher.SOCKET_DIR, ProotLauncher.TMP_DIR, ProotLauncher.SHM_DIR)) {
            File(filesDir, name).listFiles()?.forEach { it.deleteRecursively() }
        }
        File(filesDir, ROOTFS_TMP_DIR).deleteRecursively()
        File(filesDir, ROOTFS_OLD_DIR).deleteRecursively()

        val claimed = File(incomingDir, CLAIMED_ROOTFS)
        val incoming = File(incomingDir, INCOMING_ROOTFS)
        if (!incoming.exists()) claimed.renameTo(incoming)
        claimed.delete()
    }

    private suspend fun prepareRootfs(): File? {
        val claimed = File(incomingDir, CLAIMED_ROOTFS)
        if (File(incomingDir, INCOMING_ROOTFS).renameTo(claimed)) {
            updateNotification("Extracting rootfs...")
            extractRootfs(claimed)
            currentCoroutineContext().ensureActive()
            claimed.delete()
        }
        return rootfsDir.takeIf { it.isDirectory }
    }

    private suspend fun runEnvironment(rootfs: File) = coroutineScope {
        val process = try {
            ProotLauncher.launch(
                context = this@AndrosidService,
                rootfs = rootfs,
                command = listOf("/entrypoint.sh"),
            )
        } catch (e: IOException) {
            Log.e(TAG, "failed to launch the Linux environment", e)
            updateNotification("Linux environment failed to launch")
            null
        }
        val watcher = process?.let { launch { watch(it) } }

        try {
            for (event in events) {
                when (event) {
                    ACTION_ADD_AUTHORIZED_KEY -> applyKeys(rootfs)
                    ACTION_REPLACE_ROOTFS ->
                        if (File(incomingDir, INCOMING_ROOTFS).exists()) return@coroutineScope
                }
            }
        } finally {
            withContext(NonCancellable) {
                killDescendantProcesses()
                process?.waitFor()
                watcher?.join()
            }
        }
    }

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

    private fun extractRootfs(tarball: File) {
        if (!isTarSafe(tarball)) {
            Log.e(TAG, "rejected tarball with entries escaping the target directory")
            return
        }

        val tmp = File(filesDir, ROOTFS_TMP_DIR).apply {
            deleteRecursively()
            mkdirs()
        }
        Log.i(TAG, "extracting ${tarball.absolutePath} -> ${tmp.absolutePath}")

        val pb = ProcessBuilder("/system/bin/tar", "xzf", tarball.absolutePath, "-C", tmp.absolutePath)
        pb.redirectErrorStream(true)
        val process = pb.start()
        val output = process.inputStream.bufferedReader().readText()
        val exitCode = process.waitFor()

        if (exitCode != 0) {
            Log.e(TAG, "extraction failed (tar exit $exitCode):\n$output")
            tmp.deleteRecursively()
            return
        }

        val old = File(filesDir, ROOTFS_OLD_DIR)
        rootfsDir.renameTo(old)
        if (!tmp.renameTo(rootfsDir)) {
            Log.e(TAG, "could not move the new rootfs in place")
            old.renameTo(rootfsDir)
            tmp.deleteRecursively()
            return
        }
        old.deleteRecursively()
        Log.i(TAG, "rootfs extracted successfully")
    }

    private fun applyKeys(rootfs: File) {
        val keys = incomingDir.listFiles { file -> file.name.endsWith(INCOMING_KEY_SUFFIX) }
        if (keys.isNullOrEmpty()) return

        val sshDir = File(rootfs, "root/.ssh").apply { mkdirs() }
        Os.chmod(sshDir.absolutePath, "700".toInt(8))
        val authorizedKeys = File(sshDir, "authorized_keys")

        for (file in keys) {
            val pubkey = file.readText().trim()
            if (authorizedKeys.exists() && authorizedKeys.readLines().contains(pubkey)) {
                Log.i(TAG, "key already authorized, ignoring duplicate")
            } else {
                authorizedKeys.appendText(pubkey + "\n")
                Log.i(TAG, "authorized new SSH public key")
            }
            file.delete()
        }
        Os.chmod(authorizedKeys.absolutePath, "600".toInt(8))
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

    private fun isTarSafe(tarball: File): Boolean {
        val pb = ProcessBuilder("/system/bin/tar", "tvf", tarball.absolutePath)
        pb.redirectErrorStream(true)
        val process = pb.start()
        val entries = process.inputStream.bufferedReader().readLines()
        val exitCode = process.waitFor()

        if (exitCode != 0) {
            Log.e(TAG, "failed to list tarball contents (exit $exitCode)")
            return false
        }

        val listingLine = Regex("""^(\S+)\s+\S+\s+\d+\s+\S+\s+\S+\s+(.*)$""")
        val root = Paths.get("/rootfs")
        for (entry in entries) {
            val match = listingLine.matchEntire(entry)
            if (match == null) {
                Log.e(TAG, "unrecognized tar listing line: $entry")
                return false
            }
            val (mode, rest) = match.destructured
            val (name, symlinkTarget) = if (mode.firstOrNull() == 'l') {
                rest.split(" -> ", limit = 2).let { it[0] to it.getOrNull(1) }
            } else {
                rest to null
            }

            val resolvedEntry = root.resolve(name).normalize()
            if (name.startsWith("/") || !resolvedEntry.startsWith(root)) {
                Log.e(TAG, "tarball entry escapes target directory: $entry")
                return false
            }

            if (symlinkTarget != null) {
                val resolvedTarget = if (symlinkTarget.startsWith("/")) {
                    root.resolve(symlinkTarget.trimStart('/'))
                } else {
                    resolvedEntry.resolveSibling(symlinkTarget)
                }.normalize()
                if (!resolvedTarget.startsWith(root)) {
                    Log.e(TAG, "tarball symlink escapes target directory: $entry")
                    return false
                }
            }
        }
        return true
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

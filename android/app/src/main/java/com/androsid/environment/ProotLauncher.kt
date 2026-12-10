package com.androsid.environment

import android.content.Context
import android.system.Os
import java.io.File

object ProotLauncher {

    const val SOCKET_DIR = "run"
    const val TMP_DIR = "proot-tmp"
    const val SHM_DIR = "rootfs-shm"

    fun launch(
        context: Context,
        rootfs: File,
        command: List<String>,
        workingDir: String = "/root",
    ): Process {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val socketDir = File(context.filesDir, SOCKET_DIR).apply { mkdirs() }
        Os.chmod(socketDir.absolutePath, "700".toInt(8))
        val libDir = File(context.filesDir, "proot-lib").apply { mkdirs() }
        val tmpDir = File(context.filesDir, TMP_DIR).apply { mkdirs() }
        val shmDir = File(context.filesDir, SHM_DIR).apply { mkdirs() }
        Os.chmod(shmDir.absolutePath, "700".toInt(8))

        File(nativeDir, "libtalloc.so").copyTo(File(libDir, "libtalloc.so.2"), overwrite = true)
        File(nativeDir, "libandroid-shmem.so").copyTo(File(libDir, "libandroid-shmem.so"), overwrite = true)

        val proot = File(nativeDir, "libproot.so").absolutePath
        val loader = File(nativeDir, "libproot_loader.so").absolutePath

        val argv = listOf(
            proot,
            "--kill-on-exit", "--link2symlink", "--sysvipc", "-L",
            "-0",
            "-r", rootfs.absolutePath,
            "-b", "/dev", "-b", "/proc", "-b", "/sys",
            "-b", "${shmDir.absolutePath}:/dev/shm",
            "-b", "/dev/urandom:/dev/random",
            "-b", "${socketDir.absolutePath}:/run/androsid",
            "-w", workingDir,
        ) + command

        val pb = ProcessBuilder(argv)
        pb.environment()["LD_LIBRARY_PATH"] = libDir.absolutePath
        pb.environment()["PROOT_LOADER"] = loader
        pb.environment()["PROOT_TMP_DIR"] = tmpDir.absolutePath
        pb.environment()["PATH"] = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
        pb.environment()["HOME"] = workingDir
        pb.redirectErrorStream(true)
        return pb.start()
    }
}

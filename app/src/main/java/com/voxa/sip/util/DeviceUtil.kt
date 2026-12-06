package com.voxa.sip.util

import android.os.Build
import java.io.File

object DeviceUtil {

    private val cachedIsEmulator: Boolean by lazy {
        val all = buildString {
            append(Build.PRODUCT).append('|')
            append(Build.MODEL).append('|')
            append(Build.MANUFACTURER).append('|')
            append(Build.HARDWARE).append('|')
            append(Build.BRAND).append('|')
            append(Build.DEVICE).append('|')
            append(Build.FINGERPRINT)
        }.lowercase()

        if (matchesEmulatorMarkers(all)) return@lazy true

        // ro.kernel.qemu=1 is the definitive QEMU/emulator marker.
        if (runCatching {
                val clazz = Class.forName("android.os.SystemProperties")
                val get = clazz.getMethod("get", String::class.java)
                get.invoke(null, "ro.kernel.qemu") == "1"
            }.getOrDefault(false)
        ) return@lazy true

        // QEMU guest device nodes / marker files.
        val markerFiles = listOf(
            "/dev/goldfish_pipe",
            "/dev/qemu_pipe",
            "/dev/qemu_trace",
            "/system/lib/libc_malloc_debug_qemu.so",
            "/system/bin/qemu-props"
        )
        markerFiles.any { File(it).exists() }
    }

    /**
     * Pure-JVM emulator signature matcher. Avoids broad substring matches like `"nox"`
     * (which falsely matches `"knox"` on Samsung devices and triggers 2.5x mic gain).
     */
    internal fun matchesEmulatorMarkers(pipeSeparatedLower: String): Boolean {
        val tokens = pipeSeparatedLower.split('|')
        val tokenExactMarkers = setOf("nox", "vbox86", "ttvm_hdragon", "andy", "droid4x")
        if (tokens.any { it in tokenExactMarkers }) return true

        return pipeSeparatedLower.contains("sdk_gphone") ||
            pipeSeparatedLower.contains("android sdk") ||
            pipeSeparatedLower.contains("google_sdk") ||
            pipeSeparatedLower.contains("generic_x86") ||
            pipeSeparatedLower.contains("emulator") ||
            pipeSeparatedLower.contains("genymotion") ||
            pipeSeparatedLower.contains("goldfish") ||
            pipeSeparatedLower.contains("ranchu") ||
            pipeSeparatedLower.contains("qemu") ||
            pipeSeparatedLower.contains("mumu") ||
            pipeSeparatedLower.contains("vmos") ||
            pipeSeparatedLower.contains("kvm") ||
            pipeSeparatedLower.contains("bignox") ||
            pipeSeparatedLower.contains("noxplayer") ||
            pipeSeparatedLower.contains("bluestacks") ||
            pipeSeparatedLower.contains("ldplayer")
    }

    /**
     * Cached emulator detection including BlueStacks, Nox, and generic QEMU.
     */
    fun isEmulator(): Boolean = cachedIsEmulator
}

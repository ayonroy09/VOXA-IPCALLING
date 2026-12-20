package com.voxa.sip.service

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.util.Log

/**
 * Battery-conscious WakeLock controller.
 *
 * Key power invariant: NEVER holds a permanent CPU wake lock while idle.
 * - Idle state: zero wake locks held; Doze & deep sleep work normally.
 * - Registration / push wake / network switch: short bounded burst lock (<= 15s).
 * - Active call / incoming ring: bounded call wake lock, released immediately on disconnect.
 */
class SipWakeLockManager(private val context: Context) {
    private val TAG = "SipWakeLock"
    private val lock = Any()

    private var burstWakeLock: PowerManager.WakeLock? = null
    private var callCpuWakeLock: PowerManager.WakeLock? = null
    private var callWifiLock: WifiManager.WifiLock? = null
    private var proximityWakeLock: PowerManager.WakeLock? = null
    private var incomingWakeLock: PowerManager.WakeLock? = null

    /**
     * Acquires a short, self-expiring CPU wake lock for registration refresh,
     * push wakeups, or network handovers so the CPU can return to deep sleep
     * immediately once the SIP transaction completes.
     */
    fun acquireShortBurstWakeLock(durationMs: Long = 8_000L, reason: String = "sip_burst") {
        val clamped = durationMs.coerceIn(1_000L, 20_000L)
        synchronized(lock) {
            try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                val wl = burstWakeLock ?: pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "Voxa:burst"
                ).apply {
                    setReferenceCounted(false)
                    burstWakeLock = this
                }
                wl.acquire(clamped)
                Log.d(TAG, "Acquired burst wake lock (${clamped}ms) for $reason")
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to acquire burst wake lock: ${e.message}")
            }
        }
    }

    fun releaseBurstWakeLock() {
        synchronized(lock) {
            try {
                burstWakeLock?.let { if (it.isHeld) it.release() }
            } catch (_: Throwable) {}
        }
    }

    /**
     * Acquires a CPU wake lock ONLY for an active call (ringing, dialing, or confirmed).
     * Never call this while idle.
     */
    fun acquireWakeLock() {
        synchronized(lock) {
            try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                val wl = callCpuWakeLock ?: pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "Voxa:cpu_call"
                ).apply {
                    setReferenceCounted(false)
                    callCpuWakeLock = this
                }
                if (!wl.isHeld) {
                    // 2-hour hard ceiling prevents runaway battery drain if a call ever leaks
                    wl.acquire(2 * 60 * 60 * 1000L)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to acquire call wake lock: ${e.message}")
            }
            try {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                if (wm != null) {
                    val wifiLock = callWifiLock ?: wm.createWifiLock(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                        } else {
                            @Suppress("DEPRECATION")
                            WifiManager.WIFI_MODE_FULL_HIGH_PERF
                        },
                        "Voxa:wifi_call"
                    ).apply {
                        setReferenceCounted(false)
                        callWifiLock = this
                    }
                    if (!wifiLock.isHeld) {
                        wifiLock.acquire()
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to acquire call Wi-Fi lock: ${e.message}")
            }
        }
    }

    fun acquireWakeLockForIncoming() {
        synchronized(lock) {
            try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val wl = incomingWakeLock ?: pm.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,
                        "Voxa:cpu_incoming"
                    ).apply {
                        setReferenceCounted(false)
                        incomingWakeLock = this
                    }
                    wl.acquire(20_000L)
                } else {
                    @Suppress("DEPRECATION")
                    val wl = incomingWakeLock ?: pm.newWakeLock(
                        PowerManager.FULL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                        "Voxa:incoming_call_wake"
                    ).apply {
                        setReferenceCounted(false)
                        incomingWakeLock = this
                    }
                    wl.acquire(20_000L)
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to acquire incoming wake lock", e)
            }
        }
    }

    fun acquireProximityWakeLock() {
        synchronized(lock) {
            if (proximityWakeLock?.isHeld == true) return
            try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                val wl = proximityWakeLock ?: pm.newWakeLock(
                    PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                    "Voxa:proximity_call"
                ).apply {
                    setReferenceCounted(false)
                    proximityWakeLock = this
                }
                wl.acquire(2 * 60 * 60 * 1000L)
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to acquire proximity wake lock: ${e.message}")
            }
        }
    }

    fun releaseProximityWakeLock() {
        synchronized(lock) {
            try {
                proximityWakeLock?.let { if (it.isHeld) it.release() }
            } catch (_: Throwable) {}
            proximityWakeLock = null
        }
    }

    fun releaseWakeLock() {
        synchronized(lock) {
            try { callCpuWakeLock?.let { if (it.isHeld) it.release() } } catch (_: Throwable) {}
            callCpuWakeLock = null
            try { callWifiLock?.let { if (it.isHeld) it.release() } } catch (_: Throwable) {}
            callWifiLock = null
            try { incomingWakeLock?.let { if (it.isHeld) it.release() } } catch (_: Throwable) {}
            incomingWakeLock = null
            try { burstWakeLock?.let { if (it.isHeld) it.release() } } catch (_: Throwable) {}
            burstWakeLock = null
        }
        releaseProximityWakeLock()
    }
}

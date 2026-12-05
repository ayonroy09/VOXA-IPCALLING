package com.voxa.sip.service

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.voxa.sip.data.model.BatteryProfile
import com.voxa.sip.data.model.SipAccount

/**
 * RFC 8599 SIP Push Notification & Doze-Resilient Heartbeat manager.
 *
 * Responsibilities:
 * 1. Builds RFC 8599 Contact URI push parameters (`pn-provider`, `pn-param`, `pn-prid`)
 *    for SIP proxies that support push-to-wake (Kamailio, OpenSIPS, Flexisip, etc.).
 * 2. Schedules a single low-power Doze-aware `AlarmManager.setAndAllowWhileIdle`
 *    heartbeat instead of spinning continuous background coroutines or holding
 *    permanent CPU wake locks.
 * 3. Checks Android 14+ `canUseFullScreenIntent()` permission so incoming call
 *    notifications reliably wake the lock screen.
 */
object SipPushManager {
    private const val TAG = "SipPushManager"
    const val ACTION_KEEPALIVE_ALARM = "com.voxa.sip.ACTION_KEEPALIVE_ALARM"
    const val ACTION_PUSH_WAKE = "com.voxa.sip.ACTION_PUSH_WAKE"
    const val ACTION_UP_CONNECTOR_REGISTER = "org.unifiedpush.android.connector.REGISTER"
    const val ACTION_UP_DISTRIBUTOR_BROADCAST = "org.unifiedpush.android.distributor.BROADCAST"
    private const val KEEPALIVE_REQUEST_CODE = 4201

    /**
     * Generates RFC 8599 Contact URI parameters when push is configured on an account
     * or globally. Returns empty string if push is not configured (zero overhead for
     * legacy SIP PBXs that reject unknown Contact params).
     */
    fun buildRfc8599ContactParams(
        pushEnabled: Boolean,
        provider: String,
        appParam: String,
        token: String
    ): String {
        if (!pushEnabled) return ""
        val cleanProvider = provider.trim().lowercase().replace(Regex("[^a-z0-9._-]"), "")
        val cleanToken = token.trim().replace(";", "").replace(" ", "")
        if (cleanProvider.isBlank() || cleanToken.isBlank()) return ""

        val sb = StringBuilder()
        sb.append(";pn-provider=").append(cleanProvider)
        val cleanParam = appParam.trim().replace(";", "").replace(" ", "")
        if (cleanParam.isNotBlank()) {
            sb.append(";pn-param=").append(cleanParam)
        }
        sb.append(";pn-prid=").append(cleanToken)
        return sb.toString()
    }

    /**
     * Returns recommended SIP registration expiry (seconds) and UDP keep-alive interval (seconds)
     * tuned for the selected [BatteryProfile] and transport.
     */
    fun resolveKeepAliveTimings(profile: BatteryProfile, isUdp: Boolean): Pair<Int, Int> {
        // Pair(regTimeoutSec, udpKaIntervalSec)
        return when (profile) {
            BatteryProfile.ULTRA_SAVER -> 1800 to (if (isUdp) 90 else 0)
            BatteryProfile.BALANCED -> 600 to (if (isUdp) 55 else 0)
            BatteryProfile.INSTANT -> 300 to (if (isUdp) 25 else 0)
        }
    }

    fun heartbeatIntervalMs(profile: BatteryProfile): Long = when (profile) {
        BatteryProfile.ULTRA_SAVER -> 15 * 60 * 1000L // 15 minutes
        BatteryProfile.BALANCED -> 10 * 60 * 1000L    // 10 minutes
        BatteryProfile.INSTANT -> 4 * 60 * 1000L      // 4 minutes
    }

    fun scheduleKeepAliveAlarm(context: Context, profile: BatteryProfile) {
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, SipKeepAliveReceiver::class.java).apply {
                action = ACTION_KEEPALIVE_ALARM
            }
            val pi = PendingIntent.getBroadcast(
                context,
                KEEPALIVE_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val triggerAt = SystemClock.elapsedRealtime() + heartbeatIntervalMs(profile)
            // setAndAllowWhileIdle wakes the device briefly during Doze without requiring
            // SCHEDULE_EXACT_ALARM permission and allows Android to coalesce radio wakeups.
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
            Log.d(TAG, "Scheduled Doze-aware heartbeat alarm in ${heartbeatIntervalMs(profile) / 1000}s ($profile)")
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to schedule keepalive alarm: ${e.message}")
        }
    }

    fun cancelKeepAliveAlarm(context: Context) {
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, SipKeepAliveReceiver::class.java).apply {
                action = ACTION_KEEPALIVE_ALARM
            }
            val pi = PendingIntent.getBroadcast(
                context,
                KEEPALIVE_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                am.cancel(pi)
                pi.cancel()
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to cancel keepalive alarm: ${e.message}")
        }
    }

    private const val UP_PREFS = "voxa_unifiedpush_prefs"
    private const val KEY_UP_TOKEN = "up_connector_token"

    /** Returns (creating once if absent) the connector registration token sent to distributors. */
    fun getOrCreateUnifiedPushToken(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(UP_PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_UP_TOKEN, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = java.util.UUID.randomUUID().toString()
        prefs.edit().putString(KEY_UP_TOKEN, generated).apply()
        return generated
    }

    /** True if [token] matches our persisted UnifiedPush connector instance token. */
    fun isExpectedUnifiedPushToken(context: Context, token: String?): Boolean {
        if (token.isNullOrBlank()) return false
        val expected = context.applicationContext
            .getSharedPreferences(UP_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_UP_TOKEN, null)
        return !expected.isNullOrBlank() && expected == token
    }

    private fun resolveDistributorPackages(context: Context): List<String> {
        return try {
            val pm = context.packageManager
            val fromBroadcast = pm.queryBroadcastReceivers(Intent(ACTION_UP_DISTRIBUTOR_BROADCAST), 0)
                .orEmpty()
            val list = if (fromBroadcast.isNotEmpty()) {
                fromBroadcast
            } else {
                pm.queryBroadcastReceivers(Intent(ACTION_UP_CONNECTOR_REGISTER), 0).orEmpty()
            }
            list.mapNotNull { it.activityInfo?.packageName?.takeIf { pkg -> pkg != context.packageName } }
                .distinct()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * True when at least one UnifiedPush distributor app (ntfy, NextPush, Sunup, ...)
     * is installed, so instant incoming-call wakes work with zero polling.
     */
    fun hasUnifiedPushDistributor(context: Context): Boolean = resolveDistributorPackages(context).isNotEmpty()

    /**
     * Asks any installed UnifiedPush distributor for an endpoint. The distributor answers
     * with a NEW_ENDPOINT broadcast picked up by [VoxaPushReceiver], which validates the token
     * and stores the endpoint. Safe to call repeatedly: no-op when no distributor is installed.
     */
    fun registerUnifiedPush(context: Context) {
        val distributors = resolveDistributorPackages(context)
        if (distributors.isEmpty()) return
        val instanceToken = getOrCreateUnifiedPushToken(context)
        try {
            val targetPkg = distributors.first()
            val intent = Intent(ACTION_UP_CONNECTOR_REGISTER).apply {
                setPackage(targetPkg)
                putExtra("application", context.packageName)
                putExtra("token", instanceToken)
            }
            context.sendBroadcast(intent)
            Log.d(TAG, "UnifiedPush registration requested from distributor=$targetPkg")
        } catch (e: Throwable) {
            Log.w(TAG, "UnifiedPush registration failed: ${e.message}")
        }
    }

    fun canUseFullScreenIntent(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.canUseFullScreenIntent()
            } catch (_: Throwable) {
                true
            }
        } else {
            true
        }
    }

    fun openFullScreenIntentSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        return try {
            val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                data = android.net.Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Throwable) {
            Log.w(TAG, "Unable to open full-screen intent settings: ${e.message}")
            false
        }
    }
}

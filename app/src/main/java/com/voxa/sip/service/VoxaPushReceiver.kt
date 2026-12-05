package com.voxa.sip.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.voxa.sip.data.repository.AccountRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * State-of-the-art Incoming Call Push Wake Receiver.
 *
 * Supports:
 * 1. Direct Voxa push wake intents (`com.voxa.sip.ACTION_PUSH_WAKE`) from an FCM bridge
 *    or custom SIP push gateway.
 * 2. UnifiedPush distributor broadcasts (`org.unifiedpush.android.connector.MESSAGE`,
 *    `NEW_ENDPOINT`, `UNREGISTERED`) so users can receive zero-battery RFC 8599
 *    incoming call wakes via ntfy / NextPush / Sunup without Google Play Services lock-in.
 */
class VoxaPushReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "VoxaPushReceiver"
        private const val UP_ACTION_NEW_ENDPOINT = "org.unifiedpush.android.connector.NEW_ENDPOINT"
        private const val UP_ACTION_MESSAGE = "org.unifiedpush.android.connector.MESSAGE"
        private const val UP_ACTION_UNREGISTERED = "org.unifiedpush.android.connector.UNREGISTERED"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        when (action) {
            SipPushManager.ACTION_PUSH_WAKE,
            UP_ACTION_MESSAGE -> {
                if (action == UP_ACTION_MESSAGE) {
                    val token = intent.getStringExtra("token")
                    if (!SipPushManager.isExpectedUnifiedPushToken(context, token)) {
                        Log.w(TAG, "Ignoring UnifiedPush MESSAGE with mismatched connector token")
                        return
                    }
                }
                Log.i(TAG, "Incoming push wake received ($action) — waking SIP engine")
                val pendingResult = goAsync()
                val wakeLock = SipWakeLockManager(context.applicationContext)
                wakeLock.acquireShortBurstWakeLock(durationMs = 8_000L, reason = "push_incoming_wake")
                try {
                    val wakeIntent = Intent(context, SipService::class.java).apply {
                        this.action = SipPushManager.ACTION_PUSH_WAKE
                    }
                    try {
                        context.startForegroundService(wakeIntent)
                    } catch (_: Throwable) {
                        context.startService(wakeIntent)
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to wake SipService from push: ${e.message}", e)
                } finally {
                    wakeLock.releaseBurstWakeLock()
                    pendingResult.finish()
                }
            }
            UP_ACTION_NEW_ENDPOINT -> {
                val token = intent.getStringExtra("token")
                if (!SipPushManager.isExpectedUnifiedPushToken(context, token)) {
                    Log.w(TAG, "Ignoring UnifiedPush NEW_ENDPOINT with unexpected connector token")
                    return
                }
                val endpoint = intent.getStringExtra("endpoint") ?: return
                if (!endpoint.startsWith("https://", ignoreCase = true) &&
                    !endpoint.startsWith("http://", ignoreCase = true)
                ) {
                    Log.w(TAG, "Ignoring malformed UnifiedPush endpoint scheme")
                    return
                }
                Log.i(TAG, "UnifiedPush endpoint registered")
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val repo = AccountRepository(context.applicationContext)
                        repo.setPushEnabled(true)
                        repo.setPushProvider("unifiedpush")
                        repo.setPushToken(endpoint)
                    } catch (e: Throwable) {
                        Log.e(TAG, "Failed saving UnifiedPush endpoint: ${e.message}")
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
            UP_ACTION_UNREGISTERED -> {
                val token = intent.getStringExtra("token")
                if (!SipPushManager.isExpectedUnifiedPushToken(context, token)) {
                    Log.w(TAG, "Ignoring UnifiedPush UNREGISTERED with unexpected connector token")
                    return
                }
                Log.i(TAG, "UnifiedPush unregistered")
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        AccountRepository(context.applicationContext).setPushToken("")
                    } catch (_: Throwable) {} finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }
}

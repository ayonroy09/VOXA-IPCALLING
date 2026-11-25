package com.voxa.sip.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Receives Doze-aware AlarmManager heartbeat broadcasts to refresh SIP registrations
 * without keeping the CPU awake between intervals.
 */
class SipKeepAliveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != SipPushManager.ACTION_KEEPALIVE_ALARM) return
        Log.d("SipKeepAlive", "Heartbeat alarm fired — checking SIP registration")
        try {
            val svcIntent = Intent(context, SipService::class.java).apply {
                action = SipPushManager.ACTION_KEEPALIVE_ALARM
            }
            context.startService(svcIntent)
        } catch (e: Throwable) {
            // If Android blocks background startService (process was killed in Doze),
            // silently skip — no crash.
            Log.w("SipKeepAlive", "Skipped keepalive start in background: ${e.message}")
        }
    }
}

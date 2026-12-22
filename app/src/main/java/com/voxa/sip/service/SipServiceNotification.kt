package com.voxa.sip.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.voxa.sip.MainActivity
import com.voxa.sip.R
import com.voxa.sip.data.model.CallDirection
import com.voxa.sip.data.model.CallState

const val NOTIF_CHANNEL_SIP = "sip_service_v1"
// Bump the channel ID so devices that created the previous non-vibrating
// channel receive the updated call-alert behavior (channel settings are immutable).
const val NOTIF_CHANNEL_CALL = "incoming_call_v5"
const val NOTIF_CHANNEL_ONGOING = "ongoing_call_v1"
const val NOTIF_CHANNEL_MISSED = "missed_calls_v1"
const val NOTIF_CHANNEL_MIC_GATE = "call_mic_activation_v1"
const val NOTIF_ID_SERVICE = 1001
const val NOTIF_ID_INCOMING = 1002
const val NOTIF_ID_MISSED = 1003
const val NOTIF_ID_MIC_GATE = 1004

const val ACTION_ANSWER = "com.voxa.sip.ANSWER"
const val ACTION_DECLINE = "com.voxa.sip.DECLINE"
const val ACTION_HANGUP = "com.voxa.sip.HANGUP"
const val ACTION_START = "com.voxa.sip.START"
const val ACTION_STOP = "com.voxa.sip.STOP"
const val ACTION_TEST_CALL = "com.voxa.sip.TEST_CALL"
const val ACTION_SET_AUDIO_DEVICE = "com.voxa.sip.SET_AUDIO_DEVICE"
const val ACTION_SILENCE_RINGER = "com.voxa.sip.SILENCE_RINGER"

@Volatile var activeCallStartTime: Long = 0L

fun createNotificationChannels(context: Context) {
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    nm.createNotificationChannel(
        NotificationChannel(NOTIF_CHANNEL_SIP, "SIP Service", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Background SIP registration"
            setShowBadge(false)
        }
    )

    nm.createNotificationChannel(
        NotificationChannel(NOTIF_CHANNEL_CALL, "Incoming Calls", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Incoming VoIP call alerts"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(true)
            setSound(null, null)
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 800L, 600L, 800L, 600L)
        }
    )

    nm.createNotificationChannel(
        NotificationChannel(NOTIF_CHANNEL_ONGOING, "Ongoing Calls", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Active standalone VoIP call status"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
    )

    nm.createNotificationChannel(
        NotificationChannel(NOTIF_CHANNEL_MISSED, "Missed Calls", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Missed VoIP call alerts"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(true)
        }
    )

    // Silent high-importance channel used exclusively for the one-shot full-screen-intent
    // fallback if Android 14+ blocks direct CallMicGateActivity launch on answered calls.
    nm.createNotificationChannel(
        NotificationChannel(NOTIF_CHANNEL_MIC_GATE, "Call Audio Activation", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Enables microphone access when answering background calls"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
    )
}

fun postMicGateNotification(context: Context, callId: Int) {
    try {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val gateIntent = CallMicGateActivity.createIntent(context, callId)
        val pi = PendingIntent.getActivity(
            context,
            NOTIF_ID_MIC_GATE,
            gateIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, NOTIF_CHANNEL_MIC_GATE)
            .setSmallIcon(R.drawable.ic_notif_call)
            .setColor(android.graphics.Color.parseColor("#2F6B4F"))
            .setContentTitle("Voxa call audio")
            .setContentText("Activating microphone…")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSilent(true)
            .setAutoCancel(true)
            .setTimeoutAfter(2_500L)
            .setContentIntent(pi)
            .setFullScreenIntent(pi, true)
            .build()
        nm.notify(NOTIF_ID_MIC_GATE, notif)
    } catch (e: Throwable) {
        com.voxa.sip.util.SipLogger.log("CallMicGate", "postMicGateNotification failed: ${e.message}")
    }
}

fun cancelMicGateNotification(context: Context) {
    try {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIF_ID_MIC_GATE)
    } catch (_: Throwable) {}
}

fun buildServiceNotification(context: Context): Notification {
    val intent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE
    )
    val notif = NotificationCompat.Builder(context, NOTIF_CHANNEL_SIP)
        .setContentTitle("Voxa")
        .setContentText("Ready for calls • Low-power mode")
        .setSmallIcon(R.drawable.ic_notif_call)
        .setColor(android.graphics.Color.parseColor("#2F6B4F"))
        .setContentIntent(intent)
        .setSilent(true)
        .setOngoing(true)
        .build()
    notif.flags = notif.flags or Notification.FLAG_NO_CLEAR
    return notif
}

fun cancelIncomingNotification(context: Context) {
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    nm.cancel(NOTIF_ID_INCOMING)
}

fun showMissedCallNotification(context: Context, callerName: String, remoteUri: String) {
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val displayName = callerName
        .ifBlank { com.voxa.sip.ui.screens.cleanUri(remoteUri) }
        .ifBlank { "Unknown caller" }

    val tapIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val tapPi = PendingIntent.getActivity(
        context, 0, tapIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val notif = NotificationCompat.Builder(context, NOTIF_CHANNEL_MISSED)
        .setContentTitle("Missed call")
        .setContentText(displayName)
        .setSmallIcon(R.drawable.ic_notif_call)
        .setColor(android.graphics.Color.parseColor("#2F6B4F"))
        .setContentIntent(tapPi)
        .setAutoCancel(true)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .build()
    val notifId = NOTIF_ID_MISSED + ((System.currentTimeMillis() / 100L) % 500L).toInt()
    nm.notify(notifId, notif)
}

fun showCallNotificationStatic(context: Context, callerName: String = "", callId: Int = -1) {
    val session = SipEngine.callSession.value
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (session == null || session.state == CallState.DISCONNECTED || session.state == CallState.IDLE) {
        nm.cancel(NOTIF_ID_INCOMING)
        return
    }

    val isIncomingRinging = session.direction == CallDirection.INCOMING &&
            (session.state == CallState.INCOMING || session.state == CallState.EARLY)

    // When Google Phone / Android Telecom natively manages this call (SYSTEM_DIALER mode),
    // Google Phone already renders the full-screen call UI and ongoing/incoming call notification.
    // DND only suppresses incoming ringing alerts — never hide ongoing confirmed calls.
    val alertSurface = IncomingAlertPolicy.decide(
        isForeground = com.voxa.sip.AppState.isForeground,
        isSystemDialerManaged = session.isSystemDialerManaged,
        isDnd = if (isIncomingRinging) SipEngine.isDndActive() else false
    )
    if (alertSurface != IncomingAlertSurface.NOTIFICATION) {
        Log.d("SipService", "showCallNotificationStatic: skipping — callId=${session.callId} surface=$alertSurface")
        nm.cancel(NOTIF_ID_INCOMING)
        return
    }

    // A full-screen intent plus a heads-up notification for the same call shows it twice.
    // Ask for the full-screen UI only when the screen is dark or locked.
    val wantsFullScreen = run {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        IncomingAlertPolicy.wantsFullScreenIntent(pm.isInteractive, km.isKeyguardLocked)
    }

    Log.d("SipService", "showCallNotificationStatic: caller=$callerName, isForeground=${com.voxa.sip.AppState.isForeground}")

    val targetCallId = if (callId >= 0) callId else session.callId

    val channelId = if (isIncomingRinging) NOTIF_CHANNEL_CALL else NOTIF_CHANNEL_ONGOING
    val priority = if (isIncomingRinging) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_LOW

    val displayName = callerName
        .ifBlank { session.remoteDisplayName }
        .ifBlank { com.voxa.sip.ui.screens.cleanUri(session.remoteUri) }
        .ifBlank { "Unknown caller" }

    val callerPerson = androidx.core.app.Person.Builder()
        .setName(displayName)
        .setImportant(true)
        .build()

    val fullscreenIntent = Intent(context, MainActivity::class.java).apply {
        action = if (isIncomingRinging) "com.voxa.sip.ACTION_INCOMING_CALL" else "com.voxa.sip.ACTION_SHOW_CALL"
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra("callId", targetCallId)
    }
    val contentPi = PendingIntent.getActivity(
        context, targetCallId, fullscreenIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val notifBuilder = NotificationCompat.Builder(context, channelId)
        .setSmallIcon(R.drawable.ic_notif_call)
        .setColor(android.graphics.Color.parseColor("#2F6B4F"))
        .setPriority(priority)
        .setCategory(NotificationCompat.CATEGORY_CALL)
        .setContentIntent(contentPi)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setAutoCancel(false)
        .setOnlyAlertOnce(true)
        .setOngoing(true)

    if (isIncomingRinging) {
        val answerPi = PendingIntent.getService(
            context, 1,
            Intent(context, SipService::class.java).apply {
                action = ACTION_ANSWER
                putExtra("callId", targetCallId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val declinePi = PendingIntent.getService(
            context, 3,
            Intent(context, SipService::class.java).apply {
                action = ACTION_DECLINE
                putExtra("callId", targetCallId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        notifBuilder
            .setContentTitle("Incoming Call")
            .setContentText(displayName)
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(callerPerson, declinePi, answerPi))
        if (wantsFullScreen) {
            notifBuilder.setFullScreenIntent(contentPi, true)
        }
    } else {
        val hangupPi = PendingIntent.getService(
            context, 2,
            Intent(context, SipService::class.java).apply {
                action = ACTION_HANGUP
                putExtra("callId", targetCallId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val titleText = when (session.state) {
            CallState.CONFIRMED -> "Active Call"
            CallState.CALLING -> "Calling..."
            CallState.EARLY -> "Ringing..."
            CallState.CONNECTING -> "Connecting..."
            else -> "Active Call"
        }

        // Ongoing/outgoing notifications must stay silent and NEVER use setFullScreenIntent,
        // otherwise Android pops them up as an incoming-style alert over other apps.
        notifBuilder
            .setContentTitle(titleText)
            .setContentText(displayName)
            .setSilent(true)
            .setStyle(NotificationCompat.CallStyle.forOngoingCall(callerPerson, hangupPi))

        if (session.state == CallState.CONFIRMED) {
            if (activeCallStartTime == 0L) {
                activeCallStartTime = System.currentTimeMillis()
            }
            notifBuilder
                .setUsesChronometer(true)
                .setWhen(activeCallStartTime)
                .setChronometerCountDown(false)
        }
    }

    try {
        nm.notify(NOTIF_ID_INCOMING, notifBuilder.build())
    } catch (e: Throwable) {
        Log.e("SipService", "showCallNotificationStatic notify failed: ${e.message}", e)
        com.voxa.sip.util.SipLogger.log("SipService", "showCallNotificationStatic notify failed: ${e.message}")
    }
}

fun showIncomingCallNotificationStatic(context: Context, callerName: String, callId: Int) {
    showCallNotificationStatic(context, callerName, callId)
}

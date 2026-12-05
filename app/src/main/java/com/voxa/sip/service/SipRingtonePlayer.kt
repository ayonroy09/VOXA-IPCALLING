package com.voxa.sip.service

import android.content.Context
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.os.VibrationAttributes
import android.util.Log
import com.voxa.sip.data.repository.AccountRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class SipRingtonePlayer(
    private val context: Context,
    private val audioManager: AudioManager,
    private val repo: AccountRepository
) {
    private val TAG = "SipService"

    private val stateLock = Any()
    private var ringtone: Ringtone? = null
    private var mediaPlayer: android.media.MediaPlayer? = null
    @Volatile
    private var isPlayingRingtone = false
    private var ringtoneJob: Job? = null
    private var ringtoneWakeLock: PowerManager.WakeLock? = null
    private var vibrator: Vibrator? = null
    private var ringtoneSessionId = 0L

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    init {
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vibratorManager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }

    fun playRingtone() {
        val sessionToken: Long
        synchronized(stateLock) {
            if (isPlayingRingtone || ringtone?.isPlaying == true || mediaPlayer?.isPlaying == true) return
            ringtoneJob?.cancel()

            if (SipEngine.isDndActive()) {
                Log.d(TAG, "DND active, skipping ringtone and vibration")
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
                val filter = nm?.currentInterruptionFilter
                if (filter == android.app.NotificationManager.INTERRUPTION_FILTER_NONE ||
                    filter == android.app.NotificationManager.INTERRUPTION_FILTER_ALARMS
                ) {
                    Log.d(TAG, "System interruption filter ($filter) active, skipping ringtone")
                    return
                }
            }
            isPlayingRingtone = true
            ringtoneSessionId += 1L
            sessionToken = ringtoneSessionId
        }

        val ringerMode = audioManager.ringerMode
        ringtoneJob = scope.launch {
            try {
                val dndEnabled = repo.dndEnabled.first()
                if (dndEnabled || SipEngine.isDndActive()) {
                    Log.d(TAG, "DND active (repo=$dndEnabled), aborting ringtone/vibration")
                    withContext(Dispatchers.Main) { stopRingtone() }
                    return@launch
                }
                val ringtoneUriStr = repo.globalRingtone.first()
                val vibrateEnabled = repo.globalVibrate.first()
                val willAudiblyAlert = (ringerMode == AudioManager.RINGER_MODE_NORMAL && ringtoneUriStr != "silent") ||
                    (vibrator?.hasVibrator() == true && (ringerMode == AudioManager.RINGER_MODE_VIBRATE ||
                        (vibrateEnabled && ringerMode != AudioManager.RINGER_MODE_SILENT)))
                if (!willAudiblyAlert) {
                    withContext(Dispatchers.Main) { stopRingtone() }
                    return@launch
                }

                synchronized(stateLock) {
                    if (!isPlayingRingtone || ringtoneSessionId != sessionToken) return@launch
                    if (ringtoneWakeLock == null) {
                        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                        ringtoneWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Voxa:ringtone_wake").apply {
                            setReferenceCounted(false)
                        }
                    }
                    try {
                        ringtoneWakeLock?.acquire(30_000L)
                    } catch (_: Throwable) {}
                }

                withContext(Dispatchers.Main) {
                    synchronized(stateLock) {
                        if (!isPlayingRingtone || ringtoneSessionId != sessionToken ||
                            ringtone?.isPlaying == true || mediaPlayer?.isPlaying == true
                        ) {
                            return@withContext
                        }
                    }

                    if (ringerMode == AudioManager.RINGER_MODE_NORMAL && ringtoneUriStr != "silent") {
                        val ringtoneUri = if (ringtoneUriStr != null) {
                            normalizeRingtoneUri(ringtoneUriStr)
                        } else {
                            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                        }

                        var mp: android.media.MediaPlayer? = null
                        try {
                            mp = android.media.MediaPlayer()
                            mp.setDataSource(context, ringtoneUri)
                            mp.setAudioAttributes(
                                android.media.AudioAttributes.Builder()
                                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                    .build()
                            )
                            mp.isLooping = true

                            withContext(Dispatchers.IO) {
                                mp.prepare()
                            }

                            var shouldStart = false
                            synchronized(stateLock) {
                                shouldStart = isPlayingRingtone && ringtoneSessionId == sessionToken
                                if (shouldStart) {
                                    mediaPlayer?.release()
                                    mediaPlayer = mp
                                }
                            }
                            if (!shouldStart) {
                                mp.release()
                                return@withContext
                            }
                            mp.start()
                        } catch (e: Exception) {
                            Log.e(TAG, "MediaPlayer failed for ringtone, falling back to RingtoneManager", e)
                            runCatching { mp?.release() }
                            var fallback = RingtoneManager.getRingtone(context, ringtoneUri)
                            if (fallback == null) {
                                // Unresolvable URI (e.g. an old name-form android.resource
                                // URI) — use a real system ringtone rather than a default
                                // notification "ding".
                                fallback = RingtoneManager.getRingtone(
                                    context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                                )
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                fallback?.isLooping = true
                            }
                            val shouldPlayFallback = synchronized(stateLock) {
                                if (!isPlayingRingtone || ringtoneSessionId != sessionToken) {
                                    false
                                } else {
                                    ringtone = fallback
                                    true
                                }
                            }
                            if (shouldPlayFallback) {
                                fallback?.play()
                            } else {
                                runCatching { fallback?.stop() }
                            }
                        }
                    }

                    val shouldVibrate = vibrator?.hasVibrator() == true && (
                        ringerMode == AudioManager.RINGER_MODE_VIBRATE ||
                            (vibrateEnabled && ringerMode != AudioManager.RINGER_MODE_SILENT)
                        )
                    if (shouldVibrate) {
                        val effect = VibrationEffect.createWaveform(longArrayOf(0, 800, 600), 0)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            vibrator?.vibrate(
                                effect,
                                VibrationAttributes.createForUsage(VibrationAttributes.USAGE_RINGTONE)
                            )
                        } else {
                            @Suppress("DEPRECATION")
                            val attrs = android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                            @Suppress("DEPRECATION")
                            vibrator?.vibrate(effect, attrs)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to play ringtone", e)
                isPlayingRingtone = false
            }
        }
    }

    /** Normalizes an android.resource: URI to the numeric-resource form that
     *  MediaPlayer can actually open. Legacy name-form URIs like
     *  "android.resource://pkg/raw/name" are resolved to their resource id. */
    private fun normalizeRingtoneUri(raw: String): android.net.Uri {
        val uri = android.net.Uri.parse(raw)
        if (uri.scheme != android.content.ContentResolver.SCHEME_ANDROID_RESOURCE) return uri
        val parts = uri.pathSegments
        if (parts.isNullOrEmpty()) return uri
        val last = parts.last()
        last?.toIntOrNull()?.let { return uri }
        val name = last ?: return uri
        val id = context.resources.getIdentifier(name, "raw", uri.authority ?: context.packageName)
        if (id != 0) {
            return android.net.Uri.parse(
                android.content.ContentResolver.SCHEME_ANDROID_RESOURCE +
                    "://" + (uri.authority ?: context.packageName) + "/" + id
            )
        }
        return uri
    }

    fun stopRingtone() {
        synchronized(stateLock) {
            isPlayingRingtone = false
            ringtoneSessionId += 1L
            ringtoneJob?.cancel()
            ringtoneJob = null
            try {
                ringtoneWakeLock?.let { if (it.isHeld) it.release() }
            } catch (_: Throwable) {}
            try {
                ringtone?.stop()
                ringtone = null
            } catch (_: Throwable) {}
            try {
                mediaPlayer?.stop()
            } catch (_: Throwable) {}
            try {
                mediaPlayer?.release()
                mediaPlayer = null
            } catch (_: Throwable) {}
            try {
                vibrator?.cancel()
            } catch (_: Throwable) {}
        }
    }

    fun destroy() {
        stopRingtone()
        scope.cancel()
    }
}

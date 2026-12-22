package com.voxa.sip.service

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import com.voxa.sip.util.SipLogger

/**
 * Invisible 1x1 px, auto-finishing activity used only when Android 14/15 (`targetSdk 35`)
 * denies `Service.startForeground(..., PHONE_CALL | MICROPHONE)` with `SecurityException`
 * during an incoming Google Phone / Telecom call answered while Voxa is backgrounded.
 *
 * Entering `RESUMED` grants `PROCESS_STATE_TOP` briefly (~20–50 ms) without dimming or
 * blocking touches on Google Phone, allowing [SipService] to promote to `type=132`
 * (`PHONE_CALL | MICROPHONE`) and reopen PJSIP's capture stream before immediately closing.
 */
class CallMicGateActivity : Activity() {

    companion object {
        const val EXTRA_CALL_ID = "com.voxa.sip.EXTRA_MIC_GATE_CALL_ID"
        @Volatile private var resumedForCallId: Int = -2

        fun createIntent(context: Context, callId: Int): Intent =
            Intent(context, CallMicGateActivity::class.java).apply {
                putExtra(EXTRA_CALL_ID, callId)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                        Intent.FLAG_ACTIVITY_NO_HISTORY or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            }

        fun hasResumedForCall(callId: Int): Boolean = resumedForCallId == callId

        fun clearResumedState() {
            resumedForCallId = -2
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(false)
        }
        window?.apply {
            setLayout(1, 1)
            setGravity(Gravity.START or Gravity.TOP)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            addFlags(
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            )
            attributes = attributes.apply {
                alpha = 0f
                dimAmount = 0f
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val callId = intent?.getIntExtra(EXTRA_CALL_ID, -1) ?: -1
        resumedForCallId = callId
        cancelMicGateNotification(this)
        SipService.onMicGateResumed(callId)
        val hasMic = SipService.hasMicrophoneForeground()
        SipLogger.log("CallMicGate", "onResume callId=$callId -> hasMicFgs=$hasMic")
        finish()
        disableCloseTransition()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private fun disableCloseTransition() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}

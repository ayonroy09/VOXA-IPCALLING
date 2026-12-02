package com.voxa.sip.service

/**
 * Decides which single surface may announce an incoming call.
 *
 * One call must never be announced twice. The regression this guards against: Voxa's
 * in-app incoming screen, a CallStyle notification carrying a full-screen intent, and
 * that same notification's status-bar heads-up all fired for one call, so the user saw
 * a "double call" with a popup behind it.
 */
enum class IncomingAlertSurface {
    /** Nothing to show: Google Phone owns the alert, or the user silenced call alerts. */
    NONE,

    /** The app is on screen and already shows the incoming call screen. No notification. */
    IN_APP_ONLY,

    /** The app is not visible: post the CallStyle notification (optionally full-screen). */
    NOTIFICATION,
}

object IncomingAlertPolicy {

    /**
     * @param isForeground the Activity is resumed and the in-app incoming screen is live
     * @param isSystemDialerManaged Android Telecom / Google Phone is rendering this call
     * @param isDnd the user silenced call alerts
     */
    fun decide(
        isForeground: Boolean,
        isSystemDialerManaged: Boolean,
        isDnd: Boolean,
    ): IncomingAlertSurface = when {
        isSystemDialerManaged -> IncomingAlertSurface.NONE
        isDnd -> IncomingAlertSurface.NONE
        isForeground -> IncomingAlertSurface.IN_APP_ONLY
        else -> IncomingAlertSurface.NOTIFICATION
    }

    /**
     * A full-screen intent is only needed to wake a dark screen or to get past the
     * keyguard. On an interactive, unlocked screen Android also paints the notification
     * as a heads-up, so asking for both shows the same call twice.
     */
    fun wantsFullScreenIntent(screenInteractive: Boolean, keyguardLocked: Boolean): Boolean =
        !screenInteractive || keyguardLocked

    /**
     * Android 14+ can revoke the "Full screen notifications" special access on its own,
     * for example when the app is updated. The alert must still ring in that state, so the
     * call notification is posted exactly as before and the full-screen intent stays on the
     * builder: the system downgrades it to a heads-up instead of dropping the call.
     */
    fun fullScreenPermissionRequired(sdkInt: Int, canUseFullScreenIntent: Boolean): Boolean =
        sdkInt >= 34 && !canUseFullScreenIntent
}

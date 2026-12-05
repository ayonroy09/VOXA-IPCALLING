package com.voxa.sip.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telecom.CallRedirectionService
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.util.Log
import androidx.annotation.RequiresApi
import com.voxa.sip.MainActivity
import com.voxa.sip.data.model.CallIntegrationMode
import com.voxa.sip.data.model.RedirectionBehavior
import com.voxa.sip.data.repository.AccountRepository
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import java.util.concurrent.ConcurrentHashMap

/**
 * Decision logic separated from Android framework calls for deterministic unit testing.
 */
object CallRedirectionPolicy {
    private val KNOWN_EMERGENCY_NUMBERS = setOf(
        "999", "911", "112", "100", "101", "102", "108", "000", "110", "119", "199", "333", "109"
    )

    fun isKnownEmergencyNumber(rawNumber: String): Boolean {
        val digits = rawNumber.filter { it.isDigit() }
        return digits in KNOWN_EMERGENCY_NUMBERS
    }

    fun matchesPrefixRules(rawNumber: String, prefixCsv: String): Boolean {
        val cleaned = rawNumber.trim().replace(" ", "").replace("-", "")
        if (cleaned.isBlank()) return false
        val rules = prefixCsv.split(",", ";", "\n")
            .map { it.trim() }
            .filter { it.isNotBlank() }
        if (rules.isEmpty()) return false
        return rules.any { rule ->
            rule == "*" || cleaned.startsWith(rule)
        }
    }

    enum class Action { PLACE_UNMODIFIED, REDIRECT_TO_VOXA, SHOW_CHOOSER }

    fun evaluate(
        rawNumber: String,
        isSystemEmergency: Boolean,
        integrationMode: CallIntegrationMode,
        behavior: RedirectionBehavior,
        prefixCsv: String,
        hasEnabledSipAccount: Boolean
    ): Action {
        // NON-NEGOTIABLE SAFETY RULE: Never intercept or delay emergency calls.
        if (isSystemEmergency || isKnownEmergencyNumber(rawNumber)) {
            return Action.PLACE_UNMODIFIED
        }
        if (integrationMode != CallIntegrationMode.CALL_REDIRECTION || !hasEnabledSipAccount) {
            return Action.PLACE_UNMODIFIED
        }
        return when (behavior) {
            RedirectionBehavior.DISABLED -> Action.PLACE_UNMODIFIED
            RedirectionBehavior.ALWAYS_SIP -> Action.REDIRECT_TO_VOXA
            RedirectionBehavior.ASK_EVERY_TIME -> Action.SHOW_CHOOSER
            RedirectionBehavior.PREFIX_RULES_ONLY -> {
                if (matchesPrefixRules(rawNumber, prefixCsv)) Action.REDIRECT_TO_VOXA
                else Action.PLACE_UNMODIFIED
            }
        }
    }
}

/**
 * Groundwire-style CallRedirectionService (Android 10+ / API 29+).
 * Intercepts outgoing calls dialed from Android's built-in Google Phone app when
 * Voxa holds `RoleManager.ROLE_CALL_REDIRECTION`.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class VoxaCallRedirectionService : CallRedirectionService() {

    companion object {
        private const val TAG = "VoxaCallRedirect"
        private val pendingServices = ConcurrentHashMap<String, VoxaCallRedirectionService>()

        fun completeWithSim(token: String) {
            val svc = pendingServices.remove(token) ?: return
            try {
                svc.placeCallUnmodified()
            } catch (e: Throwable) {
                Log.e(TAG, "completeWithSim failed: ${e.message}", e)
            }
        }

        fun completeWithVoxaSip(context: Context, token: String, number: String) {
            val svc = pendingServices.remove(token)
            if (svc != null && svc.redirectToVoxa(number)) return
            try {
                svc?.cancelCall()
            } catch (e: Throwable) {
                Log.e(TAG, "cancelCall failed: ${e.message}", e)
            }
            launchVoxaSipCall(context, number)
        }

        fun launchVoxaSipCall(context: Context, number: String) {
            val intent = Intent(context, MainActivity::class.java).apply {
                action = "com.voxa.sip.ACTION_PLACE_SIP_CALL"
                putExtra("number", number)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            context.startActivity(intent)
        }
    }

    override fun onPlaceCall(
        handle: Uri,
        initialPhoneAccount: PhoneAccountHandle,
        allowInteractiveResponse: Boolean
    ) {
        val number = handle.schemeSpecificPart ?: ""
        val isEmergency = checkSystemEmergency(number)

        // Immediately pass through emergency numbers before any I/O
        if (isEmergency || CallRedirectionPolicy.isKnownEmergencyNumber(number)) {
            Log.i(TAG, "Emergency number detected — placing call unmodified immediately")
            placeCallUnmodified()
            return
        }

        val repo = AccountRepository(applicationContext)
        val (mode, behavior, prefixes, hasEnabledAccount) = try {
            runBlocking {
                val m = repo.callIntegrationMode.first()
                val b = repo.redirectionBehavior.first()
                val p = repo.redirectionPrefixes.first()
                val hasAcc = repo.accounts.first().any { it.isEnabled }
                Quad(m, b, p, hasAcc)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed reading redirection settings: ${e.message}")
            placeCallUnmodified()
            return
        }

        val action = CallRedirectionPolicy.evaluate(
            rawNumber = number,
            isSystemEmergency = false,
            integrationMode = mode,
            behavior = behavior,
            prefixCsv = prefixes,
            hasEnabledSipAccount = hasEnabledAccount
        )

        when (action) {
            CallRedirectionPolicy.Action.PLACE_UNMODIFIED -> placeCallUnmodified()
            CallRedirectionPolicy.Action.REDIRECT_TO_VOXA -> {
                if (!redirectToVoxa(number)) {
                    cancelCall()
                    launchVoxaSipCall(applicationContext, number)
                }
            }
            CallRedirectionPolicy.Action.SHOW_CHOOSER -> {
                if (!allowInteractiveResponse) {
                    placeCallUnmodified()
                    return
                }
                val token = java.util.UUID.randomUUID().toString()
                pendingServices[token] = this
                val chooserIntent = Intent(this, CallChooserActivity::class.java).apply {
                    putExtra(CallChooserActivity.EXTRA_TOKEN, token)
                    putExtra(CallChooserActivity.EXTRA_NUMBER, number)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    startActivity(chooserIntent)
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to launch CallChooserActivity: ${e.message}", e)
                    pendingServices.remove(token)
                    placeCallUnmodified()
                }
            }
        }
    }

    /**
     * Redirects the Telecom call ONLY when Voxa's `CAPABILITY_CALL_PROVIDER` system calling
     * account is enabled; `CallRedirectionService.redirectCall()` cannot target a `SELF_MANAGED`
     * PhoneAccount (Telecom rejects it asynchronously and leaves the call unplaced).
     */
    private fun redirectToVoxa(number: String): Boolean {
        if (!TelecomHelper.isSystemPhoneAccountEnabled(this)) {
            Log.d(TAG, "redirectToVoxa: system Calling Account not enabled — using direct Voxa leg")
            return false
        }
        return try {
            val handle = TelecomHelper.getSystemPhoneAccountHandle(this)
            val uri = Uri.parse("tel:" + Uri.encode(number))
            redirectCall(uri, handle, true)
            Log.i(TAG, "Redirected $number to Voxa's system Calling Account")
            true
        } catch (e: Throwable) {
            Log.w(TAG, "redirectCall failed, falling back to in-app call: ${e.message}")
            false
        }
    }

    private fun checkSystemEmergency(number: String): Boolean {
        if (number.isBlank()) return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                tm?.isEmergencyNumber(number) == true
            } else {
                @Suppress("DEPRECATION")
                PhoneNumberUtils.isEmergencyNumber(number)
            }
        } catch (_: Throwable) {
            false
        }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}

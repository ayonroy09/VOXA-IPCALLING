package com.voxa.sip.service

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import com.voxa.sip.R
import com.voxa.sip.data.model.CallIntegrationMode
import com.voxa.sip.data.model.SipAccount
import com.voxa.sip.data.repository.AccountRepository
import com.voxa.sip.util.SipLogger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Manages Android Telecom PhoneAccount registration and call handoff for both:
 * 1. Groundwire-style `SYSTEM_DIALER` mode (`CAPABILITY_CALL_PROVIDER` supporting `tel:` + `sip:`),
 *    which surfaces Voxa natively inside Google Phone -> Settings -> Calling accounts.
 * 2. Standalone `SELF_MANAGED` mode (`CAPABILITY_SELF_MANAGED`) for in-app call UI.
 */
object TelecomHelper {

    private const val TAG = "TelecomHelper"
    private const val ACCOUNT_ID_SYSTEM = "VOXA_SYSTEM_SIP_ACCOUNT"
    private const val ACCOUNT_ID_SELF_MANAGED = "VOXA_SELF_MANAGED_SIP_ACCOUNT"

    @Volatile
    var currentMode: CallIntegrationMode = CallIntegrationMode.DISABLED
        private set

    @Volatile
    private var lastRegisteredMode: CallIntegrationMode? = null

    @Volatile
    private var lastRegisteredKey: String? = null

    @Volatile
    private var lastRegisteredAtMs: Long = 0L

    @Volatile
    private var modeInitialized: Boolean = false

    @Volatile
    var syncSystemCallLog: Boolean = true
        private set

    fun ensureInitialized(context: Context) {
        if (modeInitialized) return
        val appCtx = context.applicationContext
        val (mode, syncLog, activeAcc) = runCatching {
            val repo = AccountRepository(appCtx)
            runBlocking {
                val m = repo.callIntegrationMode.first()
                val s = repo.syncSystemCallLog.first()
                val accs = repo.savedAccounts.first()
                val acc = accs.firstOrNull { it.isEnabled && it.isDefault } ?: accs.firstOrNull { it.isEnabled }
                Triple(m, s, acc)
            }
        }.getOrNull() ?: return
        if (!modeInitialized) {
            registerPhoneAccount(appCtx, mode, syncLog, activeAcc)
        }
    }

    fun registerPhoneAccount(
        context: Context,
        mode: CallIntegrationMode = currentMode,
        syncCallLog: Boolean = syncSystemCallLog,
        activeAccount: SipAccount?
    ) {
        val (resolvedLabel, resolvedAddress) = PhoneAccountRegistrationPolicy.resolveAccountIdentity(
            appName = context.getString(R.string.app_name),
            displayName = activeAccount?.displayName,
            username = activeAccount?.username,
            domain = activeAccount?.domain
        )
        registerPhoneAccountResolved(
            context = context,
            mode = mode,
            syncCallLog = syncCallLog,
            displayLabel = resolvedLabel,
            sipAddress = resolvedAddress
        )
    }

    fun getSystemPhoneAccountHandle(context: Context): PhoneAccountHandle {
        val componentName = ComponentName(context, SipConnectionService::class.java)
        return PhoneAccountHandle(componentName, ACCOUNT_ID_SYSTEM)
    }

    fun getSelfManagedPhoneAccountHandle(context: Context): PhoneAccountHandle {
        val componentName = ComponentName(context, SipConnectionService::class.java)
        return PhoneAccountHandle(componentName, ACCOUNT_ID_SELF_MANAGED)
    }

    fun getPhoneAccountHandle(
        context: Context,
        mode: CallIntegrationMode = currentMode
    ): PhoneAccountHandle {
        return when (mode) {
            CallIntegrationMode.SYSTEM_DIALER -> getSystemPhoneAccountHandle(context)
            else -> getSelfManagedPhoneAccountHandle(context)
        }
    }

    fun isSystemPhoneAccountEnabled(context: Context): Boolean {
        val handle = getSystemPhoneAccountHandle(context)
        // Primary signal: the account's own enabled flag.
        try {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            if (tm.getPhoneAccount(handle)?.isEnabled == true) return true
        } catch (_: Throwable) {}
        // Fallback: some OEM Telecom builds (Samsung, Xiaomi/HyperOS) report
        // isEnabled=false even after the user enabled the Calling Account, which made
        // this check show "Not enabled yet" while Google Phone ringing worked fine.
        // getCallCapablePhoneAccounts() lists only accounts the user explicitly
        // enabled, so membership there is an equally valid enabled signal.
        return try {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            tm.getCallCapablePhoneAccounts()?.any {
                it.componentName == handle.componentName && it.id == handle.id
            } == true
        } catch (_: Throwable) {
            false
        }
    }

    fun isSystemDialerActiveForCalls(context: Context): Boolean {
        return currentMode == CallIntegrationMode.SYSTEM_DIALER && isSystemPhoneAccountEnabled(context)
    }

    /**
     * Pure decision for the "your SIM is still the default" warning. Google Phone places
     * dialpad calls through the user-chosen default outgoing account; when that is the SIM,
     * the call screen shows the SIM operator's name instead of Voxa, and no app can change
     * the default programmatically (setUserSelectedOutgoingPhoneAccount is a System API) —
     * the app can only guide the user to switch it.
     *
     * @param isVoxaDefault null = cannot determine (no permission / no tel-capable accounts)
     */
    fun shouldWarnSimIsDefault(systemAccountEnabled: Boolean, isVoxaDefault: Boolean?): Boolean {
        return systemAccountEnabled && isVoxaDefault == false
    }

    /**
     * Whether Voxa's system account is the user-selected default for outgoing tel: calls.
     * Returns null when the state cannot be determined (missing permission or no default).
     */
    fun isVoxaDefaultOutgoingAccount(context: Context): Boolean? {
        return try {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
                return null
            }
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            val def = tm.getDefaultOutgoingPhoneAccount(PhoneAccount.SCHEME_TEL) ?: return null
            val handle = getSystemPhoneAccountHandle(context)
            def.componentName == handle.componentName && def.id == handle.id
        } catch (_: Throwable) {
            null
        }
    }

    fun openCallingAccountsSettings(context: Context): Boolean {
        return try {
            val intent = Intent(TelecomManager.ACTION_CHANGE_PHONE_ACCOUNTS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            android.util.Log.e(TAG, "Failed to open Calling Accounts settings", e)
            false
        }
    }

    @Synchronized
    fun registerPhoneAccount(
        context: Context,
        mode: CallIntegrationMode = currentMode,
        syncCallLog: Boolean = syncSystemCallLog,
        accountLabel: String? = null,
        sipAddress: String? = null
    ) {
        val appName = context.getString(R.string.app_name)
        val displayLabel = PhoneAccountRegistrationPolicy.phoneAccountLabel(appName, accountLabel)
        registerPhoneAccountResolved(
            context = context,
            mode = mode,
            syncCallLog = syncCallLog,
            displayLabel = displayLabel,
            sipAddress = sipAddress
        )
    }

    @Synchronized
    private fun registerPhoneAccountResolved(
        context: Context,
        mode: CallIntegrationMode,
        syncCallLog: Boolean,
        displayLabel: String,
        sipAddress: String?
    ) {
        currentMode = mode
        syncSystemCallLog = syncCallLog
        modeInitialized = true
        val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager

        fun unregisterIfPresent(handle: PhoneAccountHandle, label: String) {
            val existing = runCatching { telecomManager.getPhoneAccount(handle) }.getOrNull() ?: return
            try {
                telecomManager.unregisterPhoneAccount(existing.accountHandle)
                SipLogger.log(TAG, "Unregistered $label PhoneAccount")
            } catch (_: Throwable) {}
        }

        if (mode == CallIntegrationMode.DISABLED) {
            unregisterIfPresent(getSystemPhoneAccountHandle(context), "SYSTEM_DIALER")
            unregisterIfPresent(getSelfManagedPhoneAccountHandle(context), "SELF_MANAGED")
            lastRegisteredMode = null
            lastRegisteredKey = null
            lastRegisteredAtMs = 0L
            return
        }

        val cleanSipUri = sipAddress?.trim()
            ?.removePrefix("sip:")
            ?.removePrefix("sips:")
            ?.takeIf { it.isNotBlank() && it != "@" && !it.startsWith("@") }
            ?: "voxa@voxa.sip"
        val accountAddressUri = Uri.fromParts(PhoneAccount.SCHEME_SIP, cleanSipUri, null)
        val registrationKey = "$mode|$displayLabel|$accountAddressUri|$syncCallLog"

        val oppositeHandle = if (mode == CallIntegrationMode.SYSTEM_DIALER) {
            getSelfManagedPhoneAccountHandle(context)
        } else {
            getSystemPhoneAccountHandle(context)
        }
        unregisterIfPresent(oppositeHandle, if (mode == CallIntegrationMode.SYSTEM_DIALER) "SELF_MANAGED" else "SYSTEM_DIALER")
        lastRegisteredMode = mode

        if (mode == CallIntegrationMode.SYSTEM_DIALER) {
            val handle = getSystemPhoneAccountHandle(context)
            val existing = runCatching { telecomManager.getPhoneAccount(handle) }.getOrNull()
            val policyUnchanged = PhoneAccountRegistrationPolicy.isRegistrationUnchanged(
                existingPresent = existing != null,
                existingCapabilities = existing?.capabilities ?: 0,
                expectedCapabilities = PhoneAccount.CAPABILITY_CALL_PROVIDER,
                existingLabel = existing?.label?.toString(),
                expectedLabel = displayLabel,
                existingAddress = existing?.address?.toString(),
                expectedAddress = accountAddressUri.toString(),
                existingSubscriptionAddress = existing?.subscriptionAddress?.toString(),
                expectedSubscriptionAddress = accountAddressUri.toString(),
                existingSkipCallLogging = existing?.extras?.getBoolean("android.telecom.extra.SKIP_CALL_LOGGING", false) == true,
                expectedSkipCallLogging = !syncCallLog
            ) && existing?.supportsUriScheme(PhoneAccount.SCHEME_TEL) == true &&
                existing.supportsUriScheme(PhoneAccount.SCHEME_SIP)
            val elapsedMs = if (lastRegisteredAtMs > 0L) {
                android.os.SystemClock.elapsedRealtime() - lastRegisteredAtMs
            } else {
                Long.MAX_VALUE
            }
            if (PhoneAccountRegistrationPolicy.shouldSkipRegistration(
                    existingPresent = existing != null,
                    policyUnchanged = policyUnchanged,
                    lastRegisteredKey = lastRegisteredKey,
                    currentKey = registrationKey,
                    elapsedSinceLastMs = elapsedMs
                )
            ) {
                if (existing != null) {
                    lastRegisteredKey = registrationKey
                }
                return
            }
            if (existing != null) {
                val reasons = buildList {
                    if (existing.capabilities != PhoneAccount.CAPABILITY_CALL_PROVIDER) add("caps=${existing.capabilities}")
                    if (existing.label?.toString() != displayLabel) add("label='${existing.label}'!='${displayLabel}'")
                    if (existing.address?.toString() != accountAddressUri.toString()) add("addr='${existing.address}'")
                    if (existing.subscriptionAddress?.toString() != accountAddressUri.toString()) add("subAddr='${existing.subscriptionAddress}'")
                    if ((existing.extras?.getBoolean("android.telecom.extra.SKIP_CALL_LOGGING", false) == true) != !syncCallLog) add("skipLog")
                    if (!existing.supportsUriScheme(PhoneAccount.SCHEME_TEL) || !existing.supportsUriScheme(PhoneAccount.SCHEME_SIP)) add("schemes")
                }.joinToString(",")
                SipLogger.log(TAG, "Re-registering SYSTEM_DIALER PhoneAccount ($reasons)")
            }

            val extras = Bundle().apply {
                if (!syncCallLog) {
                    putBoolean("android.telecom.extra.SKIP_CALL_LOGGING", true)
                }
            }

            // Explicitly set SIP address & subscriptionAddress + Voxa icon so Google Phone
            // always labels this Calling Account as "Voxa" and never falls back to a SIM carrier name.
            val builder = PhoneAccount.builder(handle, displayLabel)
                .setCapabilities(PhoneAccount.CAPABILITY_CALL_PROVIDER)
                .setShortDescription("Voxa Internet Calling")
                .setAddress(accountAddressUri)
                .setSubscriptionAddress(accountAddressUri)
                .addSupportedUriScheme(PhoneAccount.SCHEME_TEL)
                .addSupportedUriScheme(PhoneAccount.SCHEME_SIP)
                .setHighlightColor(Color.parseColor("#2F6B4F"))
                .setExtras(extras)

            try {
                builder.setIcon(Icon.createWithResource(context, R.drawable.ic_notif_call))
            } catch (_: Throwable) {}

            try {
                telecomManager.registerPhoneAccount(builder.build())
                lastRegisteredKey = registrationKey
                lastRegisteredAtMs = android.os.SystemClock.elapsedRealtime()
                android.util.Log.i(TAG, "Registered SYSTEM_DIALER PhoneAccount: label='$displayLabel', addr='$cleanSipUri'")
                SipLogger.log(TAG, "Registered SYSTEM_DIALER PhoneAccount: label='$displayLabel', addr='$cleanSipUri'")
            } catch (e: Exception) {
                android.util.Log.e(TAG, "Failed to register system PhoneAccount: ${e.message}", e)
            }
        } else {
            // SELF_MANAGED or CALL_REDIRECTION (uses self-managed connection for SIP leg)
            val handle = getSelfManagedPhoneAccountHandle(context)
            val existing = runCatching { telecomManager.getPhoneAccount(handle) }.getOrNull()
            val policyUnchanged = PhoneAccountRegistrationPolicy.isRegistrationUnchanged(
                existingPresent = existing != null,
                existingCapabilities = existing?.capabilities ?: 0,
                expectedCapabilities = PhoneAccount.CAPABILITY_SELF_MANAGED,
                existingLabel = existing?.label?.toString(),
                expectedLabel = displayLabel,
                existingAddress = existing?.address?.toString(),
                expectedAddress = accountAddressUri.toString(),
                existingSubscriptionAddress = existing?.subscriptionAddress?.toString(),
                expectedSubscriptionAddress = accountAddressUri.toString(),
                existingSkipCallLogging = existing?.extras?.getBoolean("android.telecom.extra.SKIP_CALL_LOGGING", false) == true,
                expectedSkipCallLogging = !syncCallLog
            ) && existing?.supportsUriScheme("voxa") == true &&
                existing.supportsUriScheme(PhoneAccount.SCHEME_SIP) &&
                existing.supportsUriScheme(PhoneAccount.SCHEME_TEL)
            val elapsedMs = if (lastRegisteredAtMs > 0L) {
                android.os.SystemClock.elapsedRealtime() - lastRegisteredAtMs
            } else {
                Long.MAX_VALUE
            }
            if (PhoneAccountRegistrationPolicy.shouldSkipRegistration(
                    existingPresent = existing != null,
                    policyUnchanged = policyUnchanged,
                    lastRegisteredKey = lastRegisteredKey,
                    currentKey = registrationKey,
                    elapsedSinceLastMs = elapsedMs
                )
            ) {
                if (existing != null) {
                    lastRegisteredKey = registrationKey
                }
                return
            }

            val extras = Bundle().apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    @Suppress("DEPRECATION")
                    putBoolean(PhoneAccount.EXTRA_LOG_SELF_MANAGED_CALLS, syncCallLog)
                }
                if (!syncCallLog) {
                    putBoolean("android.telecom.extra.SKIP_CALL_LOGGING", true)
                }
            }

            val builder = PhoneAccount.builder(handle, displayLabel)
                .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                .setShortDescription("Voxa Internet Calling")
                .setAddress(accountAddressUri)
                .setSubscriptionAddress(accountAddressUri)
                .addSupportedUriScheme("voxa")
                .addSupportedUriScheme(PhoneAccount.SCHEME_SIP)
                .addSupportedUriScheme(PhoneAccount.SCHEME_TEL)
                .setHighlightColor(Color.parseColor("#2F6B4F"))
                .setExtras(extras)

            try {
                builder.setIcon(Icon.createWithResource(context, R.drawable.ic_notif_call))
            } catch (_: Throwable) {}

            try {
                telecomManager.registerPhoneAccount(builder.build())
                lastRegisteredKey = registrationKey
                lastRegisteredAtMs = android.os.SystemClock.elapsedRealtime()
                android.util.Log.i(TAG, "Registered SELF_MANAGED PhoneAccount: label='$displayLabel'")
                SipLogger.log(TAG, "Registered SELF_MANAGED PhoneAccount: label='$displayLabel'")
            } catch (e: Exception) {
                android.util.Log.e(TAG, "Failed to register self-managed PhoneAccount: ${e.message}", e)
            }
        }
    }

    /**
     * Reports an incoming SIP call to Telecom so Google Phone can render it natively.
     * Returns false when Telecom cannot take the call (mode disabled, Calling Account not
     * enabled by the user, or addNewIncomingCall threw) so the caller can fall back to
     * Voxa's own incoming-call UI and never miss a call.
     */
    fun reportIncomingCall(context: Context, number: String, name: String, callId: Int = -1): Boolean {
        val accountEnabled = isSystemPhoneAccountEnabled(context)
        if (!IncomingCallFallbackPolicy.shouldReportToTelecom(
                mode = when (currentMode) {
                    CallIntegrationMode.SYSTEM_DIALER -> CallIntegrationModeStub.SYSTEM_DIALER
                    CallIntegrationMode.CALL_REDIRECTION -> CallIntegrationModeStub.CALL_REDIRECTION
                    CallIntegrationMode.SELF_MANAGED -> CallIntegrationModeStub.SELF_MANAGED
                    CallIntegrationMode.DISABLED -> CallIntegrationModeStub.DISABLED
                },
                systemAccountEnabled = accountEnabled
            )
        ) {
            return false
        }

        val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        val useSystem = true
        val handle = if (useSystem) getSystemPhoneAccountHandle(context) else getSelfManagedPhoneAccountHandle(context)
        val scheme = if (useSystem) PhoneAccount.SCHEME_TEL else "voxa"
        val cleanNumber = com.voxa.sip.ui.screens.cleanUri(number).ifBlank { number.removePrefix("sip:") }

        val extras = Bundle().apply {
            putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS, Uri.fromParts(scheme, cleanNumber, null))
            if (!syncSystemCallLog) {
                putBoolean("android.telecom.extra.SKIP_CALL_LOGGING", true)
            }
            val incomingExtras = Bundle().apply {
                putString("com.voxa.sip.EXTRA_CALLER_NAME", name)
                putInt("com.voxa.sip.EXTRA_CALL_ID", callId)
                putBoolean("com.voxa.sip.EXTRA_IS_SYSTEM_MANAGED", useSystem)
                if (!syncSystemCallLog) {
                    putBoolean("android.telecom.extra.SKIP_CALL_LOGGING", true)
                }
            }
            putBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS, incomingExtras)
        }

        try {
            telecomManager.addNewIncomingCall(handle, extras)
            return true
        } catch (e: Exception) {
            android.util.Log.e(TAG, "Error reporting incoming call to Telecom: ${e.message}", e)
            return false
        }
    }

    fun placeOutgoingCall(context: Context, number: String, accountId: String): Boolean {
        if (currentMode == CallIntegrationMode.DISABLED) return false

        // Self-managed ConnectionService is often buggy on Android 8.0/8.1 (API 26/27)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return false
        }

        val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        val useSystem = isSystemDialerActiveForCalls(context)
        if (currentMode == CallIntegrationMode.SYSTEM_DIALER && !useSystem) {
            // System Calling Account is unregistered or disabled in Google Phone settings;
            // self-managed handle is not registered in this mode, so let caller place directly.
            return false
        }
        val handle = if (useSystem) getSystemPhoneAccountHandle(context) else getSelfManagedPhoneAccountHandle(context)
        val scheme = if (useSystem) PhoneAccount.SCHEME_TEL else "voxa"
        val cleanNumber = com.voxa.sip.ui.screens.cleanUri(number).ifBlank { number.removePrefix("sip:") }
        val uri = Uri.fromParts(scheme, cleanNumber, null)

        val extras = Bundle().apply {
            putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
            putString("com.voxa.sip.EXTRA_ACCOUNT_ID", accountId)
            putString("com.voxa.sip.EXTRA_RAW_NUMBER", number)
            putBoolean("com.voxa.sip.EXTRA_IS_SYSTEM_MANAGED", useSystem)
            if (!syncSystemCallLog) {
                putBoolean("android.telecom.extra.SKIP_CALL_LOGGING", true)
            }
            val subExtras = Bundle().apply {
                putString("com.voxa.sip.EXTRA_ACCOUNT_ID", accountId)
                putString("com.voxa.sip.EXTRA_RAW_NUMBER", number)
                putBoolean("com.voxa.sip.EXTRA_IS_SYSTEM_MANAGED", useSystem)
                if (!syncSystemCallLog) {
                    putBoolean("android.telecom.extra.SKIP_CALL_LOGGING", true)
                }
            }
            putBundle(TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS, subExtras)
        }

        val requiredPermission = if (useSystem) Manifest.permission.CALL_PHONE else Manifest.permission.MANAGE_OWN_CALLS
        return try {
            if (ContextCompat.checkSelfPermission(context, requiredPermission) == PackageManager.PERMISSION_GRANTED) {
                telecomManager.placeCall(uri, extras)
                true
            } else {
                android.util.Log.e(TAG, "Missing $requiredPermission permission for Telecom placeCall")
                false
            }
        } catch (e: Exception) {
            android.util.Log.e(TAG, "Error placing call via Telecom: ${e.message}", e)
            false
        }
    }
}

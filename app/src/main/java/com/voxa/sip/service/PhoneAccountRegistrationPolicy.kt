package com.voxa.sip.service

/**
 * Pure rules for (re)registering Voxa's Telecom phone accounts.
 *
 * The regression these guard against: every service start used to unregister the account it
 * was about to register again. Unregistering clears the account's enabled state and the
 * user's "default calling account" choice, so Google Phone fell back to the SIM and labelled
 * calls with the carriver name instead of Voxa.
 */
object PhoneAccountRegistrationPolicy {

    /**
     * True only when a handle from a *different* mode must be removed first. Re-registering
     * the same mode never retires anything; switching to DISABLED retires both handles in
     * its own branch of [TelecomHelper.registerPhoneAccount].
     */
    fun shouldRetirePreviousHandle(
        hasPreviousRegistration: Boolean,
        previousSameAsNew: Boolean,
        newModeIsDisabled: Boolean
    ): Boolean = hasPreviousRegistration && !previousSameAsNew && !newModeIsDisabled

    /** "Voxa" or "Voxa (Personal)" — never the bare account name, never a duplicated app name. */
    fun phoneAccountLabel(appName: String, accountLabel: String?): String {
        val trimmed = accountLabel?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.equals(appName, ignoreCase = true)) return appName
        // Guard against already-wrapped labels such as "Voxa (Personal)" being wrapped twice.
        val prefix = "$appName ("
        if (trimmed.startsWith(prefix, ignoreCase = true) && trimmed.endsWith(")")) {
            val inner = trimmed.substring(prefix.length, trimmed.length - 1).trim()
            return if (inner.isEmpty() || inner.equals(appName, ignoreCase = true)) {
                appName
            } else {
                "$appName ($inner)"
            }
        }
        return "$appName ($trimmed)"
    }

    /** Canonical SIP URI (`user@domain` or `voxa@voxa.sip`) and display label across all callers. */
    fun resolveAccountIdentity(
        appName: String,
        displayName: String?,
        username: String?,
        domain: String?
    ): Pair<String, String> {
        val label = phoneAccountLabel(appName, displayName)
        val user = username?.trim().orEmpty()
        val host = domain?.trim().orEmpty()
        val sipAddr = if (user.isNotEmpty() && host.isNotEmpty()) "$user@$host" else "voxa@voxa.sip"
        return label to sipAddr
    }

    /**
     * True when the live Telecom PhoneAccount already matches our desired definition, so
     * re-calling `TelecomManager.registerPhoneAccount()` would be a redundant broadcast that
     * can trigger OEM dialers to reset "Ask every time" SIM preferences back to default.
     */
    fun isRegistrationUnchanged(
        existingPresent: Boolean,
        existingCapabilities: Int,
        expectedCapabilities: Int,
        existingLabel: String?,
        expectedLabel: String,
        existingAddress: String?,
        expectedAddress: String,
        existingSubscriptionAddress: String?,
        expectedSubscriptionAddress: String,
        existingSkipCallLogging: Boolean,
        expectedSkipCallLogging: Boolean
    ): Boolean =
        existingPresent &&
            existingCapabilities == expectedCapabilities &&
            existingLabel == expectedLabel &&
            existingAddress == expectedAddress &&
            existingSubscriptionAddress == expectedSubscriptionAddress &&
            existingSkipCallLogging == expectedSkipCallLogging

    /**
     * Skips a redundant `TelecomManager.registerPhoneAccount()` when the live account already
     * matches, OR when Telecom has not yet finished persisting an identical registration issued
     * within [lagWindowMs] (seen in v4.7.9 at +57 ms between VoxaApplication and SipService).
     */
    fun shouldSkipRegistration(
        existingPresent: Boolean,
        policyUnchanged: Boolean,
        lastRegisteredKey: String?,
        currentKey: String,
        elapsedSinceLastMs: Long,
        lagWindowMs: Long = 5_000L
    ): Boolean =
        (existingPresent && (policyUnchanged || lastRegisteredKey == currentKey)) ||
            (lastRegisteredKey == currentKey && elapsedSinceLastMs in 0 until lagWindowMs)
}

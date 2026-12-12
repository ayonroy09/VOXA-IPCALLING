package com.voxa.sip

import com.voxa.sip.data.local.AppDatabase
import com.voxa.sip.data.local.MigrationDdl
import com.voxa.sip.data.model.CallIntegrationMode
import com.voxa.sip.data.model.EncryptionLevel
import com.voxa.sip.data.model.RedirectionBehavior
import com.voxa.sip.data.model.Transport
import com.voxa.sip.service.CallEncryptionHelper
import com.voxa.sip.service.CallRedirectionPolicy
import com.voxa.sip.service.SystemDialerDialPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PureJvmEdgeCasesTest {

    @Test
    fun prefixRulesNormalizeNumbersAndHandleEmptyWildcardAndDelimiters() {
        assertTrue(CallRedirectionPolicy.matchesPrefixRules(" +1-415 555-0100 ", "+1"))
        assertTrue(CallRedirectionPolicy.matchesPrefixRules("0961234567", "880; 096\n017"))
        assertTrue(CallRedirectionPolicy.matchesPrefixRules("123", "*"))
        assertFalse(CallRedirectionPolicy.matchesPrefixRules("   ", "*"))
        assertFalse(CallRedirectionPolicy.matchesPrefixRules("123", " , ; \n"))
        assertFalse(CallRedirectionPolicy.matchesPrefixRules("123", "34"))
    }

    @Test
    fun redirectionEvaluationKeepsEmergencyAndUnavailableCallsOnSystemDialer() {
        fun evaluate(
            rawNumber: String,
            isSystemEmergency: Boolean = false,
            mode: CallIntegrationMode = CallIntegrationMode.CALL_REDIRECTION,
            behavior: RedirectionBehavior = RedirectionBehavior.ALWAYS_SIP,
            hasAccount: Boolean = true
        ) = CallRedirectionPolicy.evaluate(
            rawNumber = rawNumber,
            isSystemEmergency = isSystemEmergency,
            integrationMode = mode,
            behavior = behavior,
            prefixCsv = "*",
            hasEnabledSipAccount = hasAccount
        )

        assertEquals(
            CallRedirectionPolicy.Action.PLACE_UNMODIFIED,
            evaluate("9-1-1", behavior = RedirectionBehavior.ALWAYS_SIP)
        )
        assertEquals(
            CallRedirectionPolicy.Action.PLACE_UNMODIFIED,
            evaluate("5551234", isSystemEmergency = true)
        )
        assertEquals(
            CallRedirectionPolicy.Action.PLACE_UNMODIFIED,
            evaluate("5551234", hasAccount = false)
        )
        assertEquals(
            CallRedirectionPolicy.Action.PLACE_UNMODIFIED,
            evaluate("5551234", mode = CallIntegrationMode.DISABLED)
        )
        assertEquals(
            CallRedirectionPolicy.Action.PLACE_UNMODIFIED,
            evaluate("5551234", behavior = RedirectionBehavior.DISABLED)
        )
        assertEquals(
            CallRedirectionPolicy.Action.REDIRECT_TO_VOXA,
            evaluate("5551234", behavior = RedirectionBehavior.PREFIX_RULES_ONLY)
        )
    }

    @Test
    fun callLogMigrationStatementsCreateAndIndividuallyRepairMissingColumns() {
        assertEquals(
            listOf(MigrationDdl.CREATE_CALL_LOGS),
            AppDatabase.callLogsMigrationStatements(emptySet())
        )
        assertEquals(
            listOf("ALTER TABLE `call_logs` ADD COLUMN `disconnectCode` INTEGER"),
            AppDatabase.callLogsMigrationStatements(setOf("id", "disconnectReason"))
        )
        assertEquals(
            listOf("ALTER TABLE `call_logs` ADD COLUMN `disconnectReason` TEXT"),
            AppDatabase.callLogsMigrationStatements(setOf("id", "disconnectCode"))
        )
        assertEquals(
            listOf(
                "ALTER TABLE `call_logs` ADD COLUMN `disconnectCode` INTEGER",
                "ALTER TABLE `call_logs` ADD COLUMN `disconnectReason` TEXT"
            ),
            AppDatabase.callLogsMigrationStatements(setOf("id"))
        )
        assertTrue(
            AppDatabase.callLogsMigrationStatements(
                setOf("id", "disconnectCode", "disconnectReason")
            ).isEmpty()
        )
    }

    @Test
    fun callDumpInspectionSeparatesTlsOnlySrtpOnlyAndExplicitlyUnencryptedMedia() {
        val tlsOnly = CallEncryptionHelper.inspectCallDump(
            dumpText = "SRTP: none",
            accountTransport = Transport.UDP,
            remoteUri = "sips:1002@example.com"
        )
        assertEquals(EncryptionLevel.SIGNALING_ONLY_TLS, tlsOnly.encryptionLevel)
        assertTrue(tlsOnly.isSignalingEncrypted)
        assertFalse(tlsOnly.isMediaEncrypted)
        assertEquals("TLS", tlsOnly.transportLabel)

        val mediaOnly = CallEncryptionHelper.inspectCallDump(
            dumpText = "crypto-suite=AES_CM_128_HMAC_SHA1_32",
            accountTransport = Transport.UDP
        )
        assertEquals(EncryptionLevel.MEDIA_ONLY_SRTP, mediaOnly.encryptionLevel)
        assertFalse(mediaOnly.isSignalingEncrypted)
        assertTrue(mediaOnly.isMediaEncrypted)
        assertEquals("AES_CM_128_HMAC_SHA1_32", mediaOnly.encryptionSuite)

        val clearMediaOverTls = CallEncryptionHelper.inspectCallDump(
            dumpText = "SRTP=0",
            accountTransport = Transport.TLS
        )
        assertEquals(EncryptionLevel.SIGNALING_ONLY_TLS, clearMediaOverTls.encryptionLevel)
        assertFalse(clearMediaOverTls.isMediaEncrypted)

        val unencrypted = CallEncryptionHelper.inspectCallDump(
            dumpText = "",
            accountTransport = Transport.UDP
        )
        assertEquals(EncryptionLevel.UNENCRYPTED, unencrypted.encryptionLevel)
        assertEquals("UDP", unencrypted.transportLabel)
    }

    @Test
    fun `system dialer holds the call until the account is registered`() {
        // Cold start from Google Phone: the account is still REGISTERING, dialing fails and
        // the user had to dial twice. The gate now waits (bounded) instead of dialing blind.
        assertTrue(SystemDialerDialPolicy.shouldWaitForRegistration(true, registered = false, waitedMs = 0))
        assertTrue(SystemDialerDialPolicy.shouldWaitForRegistration(true, registered = false, waitedMs = 2_400))
        assertFalse(SystemDialerDialPolicy.shouldWaitForRegistration(true, registered = true, waitedMs = 0))
        assertFalse(
            SystemDialerDialPolicy.shouldWaitForRegistration(
                true, registered = false, waitedMs = 2_500
            )
        )
        // In-app dialing keeps the engine warm and is never delayed.
        assertFalse(SystemDialerDialPolicy.shouldWaitForRegistration(false, registered = false, waitedMs = 0))
    }

    @Test
    fun `failed dial is retried exactly once`() {
        assertTrue(SystemDialerDialPolicy.shouldRetryDial(0, makeCallSucceeded = false))
        assertFalse(SystemDialerDialPolicy.shouldRetryDial(1, makeCallSucceeded = false))
        assertFalse(SystemDialerDialPolicy.shouldRetryDial(0, makeCallSucceeded = true))
        assertFalse(SystemDialerDialPolicy.shouldRetryDial(1, makeCallSucceeded = true))
        assertEquals(2, SystemDialerDialPolicy.MAX_DIAL_ATTEMPTS)
    }
}

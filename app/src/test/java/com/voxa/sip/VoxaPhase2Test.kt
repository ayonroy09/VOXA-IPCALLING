package com.voxa.sip

import com.voxa.sip.data.model.CallIntegrationMode
import com.voxa.sip.data.model.EncryptionLevel
import com.voxa.sip.data.model.RedirectionBehavior
import com.voxa.sip.data.model.SipAccount
import com.voxa.sip.data.model.SrtpMode
import com.voxa.sip.data.model.Transport
import com.voxa.sip.data.repository.BalanceRepository
import com.voxa.sip.service.CallEncryptionHelper
import com.voxa.sip.service.CallRedirectionPolicy
import com.voxa.sip.service.TelecomHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoxaPhase2Test {

    @Test
    fun balanceRepositoryStrictDomainMatchingPreventsCredentialLeak() {
        val amarIp = SipAccount(domain = "sip.amarip.net", balanceEnabled = true)
        assertTrue(BalanceRepository.isBalanceSupported(amarIp))
        assertEquals("৳", BalanceRepository.resolveCurrencySymbol(amarIp))

        val webVoice = SipAccount(domain = "103.129.202.202", balanceEnabled = true)
        assertTrue(BalanceRepository.isBalanceSupported(webVoice))
        assertEquals("৳", BalanceRepository.resolveCurrencySymbol(webVoice))

        val unknownPbx = SipAccount(domain = "pbx.mycompany.local", balanceEnabled = true)
        assertFalse(BalanceRepository.isBalanceSupported(unknownPbx))
        assertEquals("$", BalanceRepository.resolveCurrencySymbol(unknownPbx))

        val customHttpRejected = SipAccount(
            domain = "pbx.mycompany.local",
            balanceEnabled = true,
            balanceApiUrl = "http" + "://insecure.local/login"
        )
        assertFalse(BalanceRepository.isBalanceSupported(customHttpRejected))

        val customHttpsAllowed = SipAccount(
            domain = "pbx.mycompany.local",
            balanceEnabled = true,
            balanceApiUrl = "https" + "://billing.mycompany.local/api/login",
            currencySymbol = "€"
        )
        assertTrue(BalanceRepository.isBalanceSupported(customHttpsAllowed))
        assertEquals("€", BalanceRepository.resolveCurrencySymbol(customHttpsAllowed))
    }

    @Test
    fun callEncryptionHelperDetectsTlsAndSrtpFromCallDump() {
        val fullDump = """
            [CONFIRMED] To: <sips:1002@pbx.local>
            #0 audio PCMU @8kHz, sendrecv, peer=198.51.100.10:4000
            SRTP status: active, crypto-suite=AES_CM_128_HMAC_SHA1_80
        """.trimIndent()
        val fullInfo = CallEncryptionHelper.inspectCallDump(
            dumpText = fullDump,
            accountTransport = Transport.TLS,
            remoteUri = "sips:1002@pbx.local"
        )
        assertTrue(fullInfo.isSignalingEncrypted)
        assertTrue(fullInfo.isMediaEncrypted)
        assertEquals(EncryptionLevel.FULL_TLS_SRTP, fullInfo.encryptionLevel)
        assertEquals("AES_CM_128_HMAC_SHA1_80", fullInfo.encryptionSuite)

        val unencrypted = CallEncryptionHelper.inspectCallDump(
            dumpText = "#0 audio PCMU @8kHz, SRTP: none",
            accountTransport = Transport.UDP,
            remoteUri = "sip:1002@pbx.local"
        )
        assertEquals(EncryptionLevel.UNENCRYPTED, unencrypted.encryptionLevel)
        assertTrue(
            CallEncryptionHelper.isMandatoryEncryptionViolated(
                SipAccount(srtpMode = SrtpMode.MANDATORY),
                unencrypted
            )
        )
        assertFalse(
            CallEncryptionHelper.isMandatoryEncryptionViolated(
                SipAccount(srtpMode = SrtpMode.OPTIONAL),
                unencrypted
            )
        )
    }

    @Test
    fun callRedirectionPolicyAlwaysBypassesEmergencyNumbers() {
        for (emergency in listOf("999", "911", "112", "100")) {
            val action = CallRedirectionPolicy.evaluate(
                rawNumber = emergency,
                isSystemEmergency = false,
                integrationMode = CallIntegrationMode.CALL_REDIRECTION,
                behavior = RedirectionBehavior.ALWAYS_SIP,
                prefixCsv = "*",
                hasEnabledSipAccount = true
            )
            assertEquals(CallRedirectionPolicy.Action.PLACE_UNMODIFIED, action)
        }

        val askAction = CallRedirectionPolicy.evaluate(
            rawNumber = "+8801711223344",
            isSystemEmergency = false,
            integrationMode = CallIntegrationMode.CALL_REDIRECTION,
            behavior = RedirectionBehavior.ASK_EVERY_TIME,
            prefixCsv = "+880",
            hasEnabledSipAccount = true
        )
        assertEquals(CallRedirectionPolicy.Action.SHOW_CHOOSER, askAction)

        val prefixMatch = CallRedirectionPolicy.evaluate(
            rawNumber = "+8801711223344",
            isSystemEmergency = false,
            integrationMode = CallIntegrationMode.CALL_REDIRECTION,
            behavior = RedirectionBehavior.PREFIX_RULES_ONLY,
            prefixCsv = "+880,096",
            hasEnabledSipAccount = true
        )
        assertEquals(CallRedirectionPolicy.Action.REDIRECT_TO_VOXA, prefixMatch)

        val prefixMiss = CallRedirectionPolicy.evaluate(
            rawNumber = "+14155550100",
            isSystemEmergency = false,
            integrationMode = CallIntegrationMode.CALL_REDIRECTION,
            behavior = RedirectionBehavior.PREFIX_RULES_ONLY,
            prefixCsv = "+880,096",
            hasEnabledSipAccount = true
        )
        assertEquals(CallRedirectionPolicy.Action.PLACE_UNMODIFIED, prefixMiss)
    }

    @Test
    fun sipPushManagerBuildsRfc8599ParamsAndBatteryTimings() {
        assertEquals(
            "",
            com.voxa.sip.service.SipPushManager.buildRfc8599ContactParams(
                pushEnabled = false,
                provider = "fcm",
                appParam = "com.voxa.sip",
                token = "tok123"
            )
        )
        assertEquals(
            ";pn-provider=fcm;pn-param=com.voxa.sip;pn-prid=tok123",
            com.voxa.sip.service.SipPushManager.buildRfc8599ContactParams(
                pushEnabled = true,
                provider = "FCM",
                appParam = "com.voxa.sip",
                token = "tok123"
            )
        )
        val (regTimeoutUdp, udpKa) = com.voxa.sip.service.SipPushManager.resolveKeepAliveTimings(
            com.voxa.sip.data.model.BatteryProfile.BALANCED,
            isUdp = true
        )
        assertEquals(600, regTimeoutUdp)
        assertEquals(55, udpKa)

        val (regTimeoutTls, tlsKa) = com.voxa.sip.service.SipPushManager.resolveKeepAliveTimings(
            com.voxa.sip.data.model.BatteryProfile.ULTRA_SAVER,
            isUdp = false
        )
        assertEquals(1800, regTimeoutTls)
        assertEquals(0, tlsKa)
    }

    @Test
    fun simDefaultWarningOnlyWhenVoxaEnabledButNotDefault() {
        // Voxa account not enabled in system settings -> no warning (setup card covers it).
        assertFalse(TelecomHelper.shouldWarnSimIsDefault(systemAccountEnabled = false, isVoxaDefault = false))
        assertFalse(TelecomHelper.shouldWarnSimIsDefault(systemAccountEnabled = false, isVoxaDefault = true))

        // Voxa enabled and it IS the default -> no warning needed.
        assertFalse(TelecomHelper.shouldWarnSimIsDefault(systemAccountEnabled = true, isVoxaDefault = true))

        // Voxa enabled but the SIM is the user's default tel: account -> warn.
        assertTrue(TelecomHelper.shouldWarnSimIsDefault(systemAccountEnabled = true, isVoxaDefault = false))

        // Unknown state (missing permission / no default) -> never warn.
        assertFalse(TelecomHelper.shouldWarnSimIsDefault(systemAccountEnabled = true, isVoxaDefault = null))
    }
}

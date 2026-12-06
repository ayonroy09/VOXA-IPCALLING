package com.voxa.sip

import com.voxa.sip.data.model.SipAccount
import com.voxa.sip.data.repository.BalanceRepository
import com.voxa.sip.service.EchoControl
import com.voxa.sip.util.DeviceUtil
import com.voxa.sip.util.SipLogger
import com.voxa.sip.util.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RoutineAuditTest {

    @Before
    fun resetLogger() {
        SipLogger.clear()
    }

    @Test
    fun echoControlRespectsGlobalAndAccountFlagsAndUint8Bounds() {
        assertEquals(true to true, EchoControl.resolveAudioProcessing(true, true, false, false))
        assertEquals(true to false, EchoControl.resolveAudioProcessing(true, false, false, false))
        assertEquals(true to true, EchoControl.resolveAudioProcessing(false, false, true, true))
        assertEquals(false to false, EchoControl.resolveAudioProcessing(false, true, false, false))

        val preferredPcma = EchoControl.resolveCodecPriority("pcma/8000/1", "pcma", isEnabled = true)
        val defaultOpus = EchoControl.resolveCodecPriority("opus/48000/2", "pcma", isEnabled = true)
        val dtmf = EchoControl.resolveCodecPriority("telephone-event/8000", "pcma", isEnabled = true)
        val disabled = EchoControl.resolveCodecPriority("pcmu/8000/1", "pcma", isEnabled = false)

        assertTrue(preferredPcma in 0..255)
        assertTrue(defaultOpus in 0..255)
        assertTrue(preferredPcma > defaultOpus)
        assertEquals(100, dtmf)
        assertEquals(0, disabled)
    }

    @Test
    fun deviceUtilDoesNotFalseMatchSamsungKnoxAsNoxEmulator() {
        val samsungKnox = "s5e9945|sm-s928b|samsung|s5e9945_knox|samsung|e3q|samsung/e3qxxx/knox_v3"
        assertFalse(DeviceUtil.matchesEmulatorMarkers(samsungKnox))

        assertTrue(DeviceUtil.matchesEmulatorMarkers("nox|sm-n975f|bignox|nox|bignox|nox|release-keys"))
        assertTrue(DeviceUtil.matchesEmulatorMarkers("sdk_gphone64_x86_64|sdk_gphone|google|ranchu|google|emu64x|userdebug"))
        assertTrue(DeviceUtil.matchesEmulatorMarkers("a5000|bluestacks|samsung|bst|samsung|bst|user"))
    }

    @Test
    fun balanceRepositoryNormalizesUppercaseSchemesAndValidatesCustomHttpsUrls() {
        assertEquals("sip.amarip.net", BalanceRepository.normalizeHost("SIP:sip.amarip.net:5060;transport=tcp"))
        assertEquals("billing.webvoice.net", BalanceRepository.normalizeHost("SIPS:billing.webvoice.net:5061"))

        val uppercaseAmarIp = SipAccount(domain = "SIP:sip.amarip.net:5060", balanceEnabled = true)
        assertTrue(BalanceRepository.isBalanceSupported(uppercaseAmarIp))

        val hostlessHttps = SipAccount(domain = "pbx.local", balanceEnabled = true, balanceApiUrl = "https://")
        assertFalse(BalanceRepository.isBalanceSupported(hostlessHttps))
    }

    @Test
    fun sipLoggerIsThreadSafeAndCapsAt500Entries() {
        val threads = 6
        val perThread = 120
        val pool = Executors.newFixedThreadPool(threads)
        val latch = CountDownLatch(threads)

        repeat(threads) { worker ->
            pool.submit {
                try {
                    repeat(perThread) { idx ->
                        SipLogger.log("Worker$worker", "msg-$idx")
                    }
                } finally {
                    latch.countDown()
                }
            }
        }

        assertTrue(latch.await(10, TimeUnit.SECONDS))
        pool.shutdown()

        val logs = SipLogger.logs.value
        assertEquals(500, logs.size)
        SipLogger.clear()
        assertTrue(SipLogger.logs.value.isEmpty())
    }

    @Test
    fun updateCheckerComparesSemVerAndPreReleasesAccurately() {
        assertTrue(UpdateChecker.isNewerVersion("4.6.1", "v4.7.0"))
        assertFalse(UpdateChecker.isNewerVersion("4.6.1", "v4.6.1"))
        assertFalse(UpdateChecker.isNewerVersion("4.6.1", "v4.6.0"))
        assertTrue(UpdateChecker.isNewerVersion("4.6.1-rc.1", "4.6.1"))
        assertTrue(UpdateChecker.isNewerVersion("4.6.1", "4.6.2-beta.1"))
    }
}

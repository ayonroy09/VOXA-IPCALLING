package com.voxa.sip.service

import com.voxa.sip.data.model.EncryptionLevel
import com.voxa.sip.data.model.SipAccount
import com.voxa.sip.data.model.SrtpMode
import com.voxa.sip.data.model.Transport
import org.pjsip.pjsua2.pjmedia_srtp_use

data class CallEncryptionInfo(
    val isSignalingEncrypted: Boolean,
    val isMediaEncrypted: Boolean,
    val encryptionSuite: String,
    val encryptionLevel: EncryptionLevel,
    val transportLabel: String
)

data class SrtpEngineParams(
    val srtpUse: pjmedia_srtp_use,
    val srtpSecureSignaling: Int
)

/**
 * Maps Voxa account encryption preferences to PJSIP 2.5 SRTP parameters and
 * parses live PJSIP call dumps (without calling the SIGABRT-prone getMedTransportInfo)
 * to verify active TLS signaling and SRTP media encryption.
 */
object CallEncryptionHelper {

    /**
     * Resolves PJSIP `AccountMediaConfig.srtpUse` and `srtpSecureSignaling`.
     *
     * PJSIP `srtpSecureSignaling` semantics:
     * - 0: SRTP allowed on any signaling transport (UDP/TCP/TLS)
     * - 1: Requires TLS signaling hop-by-hop (protects SDES SDP crypto keys)
     * - 2: Requires end-to-end `sips:` URI
     */
    fun resolveSrtpParams(account: SipAccount): SrtpEngineParams {
        val use = when (account.srtpMode) {
            SrtpMode.DISABLED -> pjmedia_srtp_use.PJMEDIA_SRTP_DISABLED
            SrtpMode.OPTIONAL -> pjmedia_srtp_use.PJMEDIA_SRTP_OPTIONAL
            SrtpMode.MANDATORY -> pjmedia_srtp_use.PJMEDIA_SRTP_MANDATORY
        }
        val secureSignaling = when {
            account.srtpMode == SrtpMode.DISABLED -> 0
            account.useSipsUri -> 2
            account.transport == Transport.TLS && account.requireSecureSignaling -> 1
            account.srtpMode == SrtpMode.MANDATORY && account.requireSecureSignaling -> 1
            else -> 0
        }
        return SrtpEngineParams(srtpUse = use, srtpSecureSignaling = secureSignaling)
    }

    /**
     * Evaluates encryption state from a PJSIP `call.dump(true, " ")` string and the
     * account transport configuration. Safe for both live PJSIP calls and unit tests.
     */
    fun inspectCallDump(
        dumpText: String,
        accountTransport: Transport,
        remoteUri: String = ""
    ): CallEncryptionInfo {
        val normalized = dumpText.uppercase()
        val isTls = accountTransport == Transport.TLS ||
            remoteUri.contains("sips:", ignoreCase = true) ||
            remoteUri.contains("transport=tls", ignoreCase = true) ||
            normalized.contains("TRANSPORT=TLS") ||
            normalized.contains("TLS:")

        val cipherRegex = Regex("""(AES_CM_128_HMAC_SHA1_(?:80|32)|AES_256_CM_HMAC_SHA1_(?:80|32)|AEAD_AES_(?:128|256)_GCM)""")
        val detectedCipher = cipherRegex.find(normalized)?.groupValues?.get(1)

        val hasSrtpMarker = detectedCipher != null ||
            normalized.contains("SRTP ACTIVE") ||
            normalized.contains("SRTP=ACTIVE") ||
            normalized.contains("RTP/SAVP") ||
            (normalized.contains("SRTP") && !normalized.contains("SRTP: NONE") && !normalized.contains("SRTP=0"))

        val level = when {
            isTls && hasSrtpMarker -> EncryptionLevel.FULL_TLS_SRTP
            hasSrtpMarker -> EncryptionLevel.MEDIA_ONLY_SRTP
            isTls -> EncryptionLevel.SIGNALING_ONLY_TLS
            else -> EncryptionLevel.UNENCRYPTED
        }

        val suite = when {
            detectedCipher != null -> detectedCipher
            hasSrtpMarker -> "SDES-SRTP (AES-128)"
            isTls -> "TLS Signaling Only"
            else -> "Unencrypted"
        }

        val transportLabel = when {
            isTls -> "TLS"
            accountTransport == Transport.TCP || remoteUri.contains("transport=tcp", ignoreCase = true) -> "TCP"
            else -> "UDP"
        }

        return CallEncryptionInfo(
            isSignalingEncrypted = isTls,
            isMediaEncrypted = hasSrtpMarker,
            encryptionSuite = suite,
            encryptionLevel = level,
            transportLabel = transportLabel
        )
    }

    /**
     * Returns true if the account mandates SRTP encryption and the active media stream
     * did NOT negotiate SRTP (fail-closed enforcement).
     */
    fun isMandatoryEncryptionViolated(account: SipAccount?, info: CallEncryptionInfo): Boolean {
        if (account == null) return false
        return account.srtpMode == SrtpMode.MANDATORY && !info.isMediaEncrypted
    }
}

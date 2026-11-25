package com.voxa.sip.service

import com.voxa.sip.data.model.Transport
import org.pjsip.pjsua2.Endpoint
import org.pjsip.pjsua2.TransportConfig
import org.pjsip.pjsua2.pjsip_ssl_method
import org.pjsip.pjsua2.pjsip_transport_type_e

class SipTransportManager {

    var udpTransportId = -1
    var tcpTransportId = -1
    var tlsTransportId = -1
    var tlsVerifiedTransportId = -1

    private var hadUdp = false
    private var hadTcp = false
    private var hadTls = false
    private var hadTlsVerified = false
    private var lastCaListFile: String? = null

    fun createTransport(
        ep: Endpoint,
        tp: Transport,
        log: (String, Boolean) -> Unit,
        verifyServer: Boolean = false,
        caListFile: String? = null
    ) {
        try {
            when (tp) {
                Transport.UDP -> {
                    if (udpTransportId != -1) return
                    val sipTpCfg = TransportConfig().apply { port = 0 }
                    udpTransportId = ep.transportCreate(pjsip_transport_type_e.PJSIP_TRANSPORT_UDP, sipTpCfg)
                    hadUdp = true
                    log("Created UDP transport id=$udpTransportId", false)
                }
                Transport.TCP -> {
                    if (tcpTransportId != -1) return
                    val tcpTpCfg = TransportConfig().apply { port = 0 }
                    tcpTransportId = ep.transportCreate(pjsip_transport_type_e.PJSIP_TRANSPORT_TCP, tcpTpCfg)
                    hadTcp = true
                    log("Created TCP transport id=$tcpTransportId", false)
                }
                Transport.TLS -> {
                    if (verifyServer) {
                        if (tlsVerifiedTransportId != -1) return
                        lastCaListFile = caListFile
                        val tlsTpCfg = TransportConfig().apply {
                            port = 0
                            tlsConfig.method = pjsip_ssl_method.PJSIP_TLSV1_2_METHOD
                            tlsConfig.verifyServer = true
                            tlsConfig.verifyClient = false
                            if (!caListFile.isNullOrBlank()) {
                                tlsConfig.caListFile = caListFile
                            }
                        }
                        tlsVerifiedTransportId = ep.transportCreate(pjsip_transport_type_e.PJSIP_TRANSPORT_TLS, tlsTpCfg)
                        hadTlsVerified = true
                        log("Created verified TLS 1.2 transport id=$tlsVerifiedTransportId (ca=${!caListFile.isNullOrBlank()})", false)
                    } else {
                        if (tlsTransportId != -1) return
                        val tlsTpCfg = TransportConfig().apply {
                            port = 0
                            tlsConfig.method = pjsip_ssl_method.PJSIP_TLSV1_2_METHOD
                            tlsConfig.verifyServer = false
                            tlsConfig.verifyClient = false
                        }
                        tlsTransportId = ep.transportCreate(pjsip_transport_type_e.PJSIP_TRANSPORT_TLS, tlsTpCfg)
                        hadTls = true
                        log("Created TLS 1.2 transport id=$tlsTransportId (verifyServer=false)", false)
                    }
                }
            }
        } catch (e: Exception) {
            log("Failed to create $tp transport (verifyServer=$verifyServer): ${e.message}", true)
        }
    }

    fun getTransportId(tp: Transport, verifyServer: Boolean = false): Int = when (tp) {
        Transport.UDP -> udpTransportId
        Transport.TCP -> tcpTransportId
        Transport.TLS -> if (verifyServer && tlsVerifiedTransportId != -1) tlsVerifiedTransportId else tlsTransportId
    }

    fun createTransports(ep: Endpoint, log: (String, Boolean) -> Unit) {
        createTransport(ep, Transport.UDP, log)
        createTransport(ep, Transport.TCP, log)
        createTransport(ep, Transport.TLS, log)
    }

    fun closeTransports(ep: Endpoint, log: (String, Boolean) -> Unit) {
        if (udpTransportId != -1) {
            try { ep.transportClose(udpTransportId) } catch (e: Throwable) { log("close UDP transport failed: ${e.message}", true) }
            udpTransportId = -1
        }
        if (tcpTransportId != -1) {
            try { ep.transportClose(tcpTransportId) } catch (e: Throwable) { log("close TCP transport failed: ${e.message}", true) }
            tcpTransportId = -1
        }
        if (tlsTransportId != -1) {
            try { ep.transportClose(tlsTransportId) } catch (e: Throwable) { log("close TLS transport failed: ${e.message}", true) }
            tlsTransportId = -1
        }
        if (tlsVerifiedTransportId != -1) {
            try { ep.transportClose(tlsVerifiedTransportId) } catch (e: Throwable) { log("close verified TLS transport failed: ${e.message}", true) }
            tlsVerifiedTransportId = -1
        }
    }

    fun recreateTransports(ep: Endpoint, log: (String, Boolean) -> Unit) {
        if (hadUdp) createTransport(ep, Transport.UDP, log)
        if (hadTcp) createTransport(ep, Transport.TCP, log)
        if (hadTls) createTransport(ep, Transport.TLS, log, verifyServer = false)
        if (hadTlsVerified) createTransport(ep, Transport.TLS, log, verifyServer = true, caListFile = lastCaListFile)
        log("Transports recreated: UDP=$udpTransportId, TCP=$tcpTransportId, TLS=$tlsTransportId, TLS_V=$tlsVerifiedTransportId", false)
    }
}

package com.voxa.sip.util

import android.content.Context
import android.util.Base64
import android.util.Log
import java.io.File
import java.security.KeyStore
import java.security.cert.X509Certificate

/**
 * Exports Android's trusted system root CA certificates into a single PEM bundle inside
 * app-private storage so PJSIP 2.5's `TlsConfig.caListFile` can enforce strict server
 * certificate verification when `account.tlsVerifyServer` is enabled.
 */
object TlsCaHelper {
    private const val TAG = "TlsCaHelper"
    private const val BUNDLE_FILENAME = "voxa_system_cas.pem"

    @Volatile
    private var cachedPath: String? = null

    fun ensureSystemCaBundle(context: Context): String? {
        cachedPath?.let { existing ->
            if (File(existing).let { it.exists() && it.length() > 1024 }) return existing
        }
        return try {
            val outFile = File(context.filesDir, BUNDLE_FILENAME)
            if (outFile.exists() && outFile.length() > 1024) {
                cachedPath = outFile.absolutePath
                return cachedPath
            }
            val keyStore = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
            val sb = StringBuilder()
            val aliases = keyStore.aliases()
            var count = 0
            while (aliases.hasMoreElements()) {
                val alias = aliases.nextElement()
                val cert = keyStore.getCertificate(alias) as? X509Certificate ?: continue
                sb.append("-----BEGIN CERTIFICATE-----\n")
                sb.append(Base64.encodeToString(cert.encoded, Base64.DEFAULT))
                if (!sb.endsWith("\n")) sb.append("\n")
                sb.append("-----END CERTIFICATE-----\n")
                count++
            }
            if (count == 0) return null
            outFile.writeText(sb.toString(), Charsets.UTF_8)
            cachedPath = outFile.absolutePath
            Log.d(TAG, "Generated system CA bundle with $count root certs at ${outFile.absolutePath}")
            cachedPath
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to generate system CA bundle: ${e.message}", e)
            null
        }
    }
}

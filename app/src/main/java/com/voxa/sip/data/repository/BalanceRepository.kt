package com.voxa.sip.data.repository

import android.util.Log
import com.voxa.sip.data.model.SipAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Hardened live balance fetcher for SIP accounts.
 *
 * Security invariant: NEVER sends SIP credentials to any third-party billing endpoint
 * unless the account's SIP domain strictly matches that provider's host/IP OR the user
 * explicitly configured a custom HTTPS `balanceApiUrl` on that account.
 */
object BalanceRepository {
    private const val TAG = "BalanceRepository"

    private val AMARIP_HOSTS = setOf("amarip.net", "sip.amarip.net", "billing.amarip.net", "103.170.231.10")
    private val WEBVOICE_HOSTS = setOf("webvoice.net", "sip.webvoice.net", "billing.webvoice.net", "103.129.202.202")

    fun normalizeHost(domain: String): String {
        return domain.trim()
            .removePrefix("sip:")
            .removePrefix("sips:")
            .substringBefore(";")
            .substringBefore(":")
            .trim()
            .lowercase()
    }

    /**
     * Resolves the strictly authorized balance API endpoint(s) for [account].
     * Returns an empty list for unrecognized providers (zero credential leakage).
     */
    fun resolveEndpointsForAccount(account: SipAccount): List<String> {
        if (!account.balanceEnabled) return emptyList()

        val customUrl = account.balanceApiUrl.trim()
        if (customUrl.isNotBlank()) {
            // Require HTTPS for custom balance APIs to prevent plaintext credential exposure
            return if (customUrl.startsWith("https://", ignoreCase = true)) {
                listOf(customUrl)
            } else {
                emptyList()
            }
        }

        val host = normalizeHost(account.domain)
        if (host.isBlank()) return emptyList()

        return when {
            host in AMARIP_HOSTS || host.endsWith(".amarip.net") -> listOf(
                "https://sip.amarip.net/api/mobile/login",
                "https://billing.amarip.net/api/mobile/login"
            )
            host in WEBVOICE_HOSTS || host.endsWith(".webvoice.net") -> listOf(
                "https://billing.webvoice.net/api/mobile/login"
            )
            else -> emptyList()
        }
    }

    fun isBalanceSupported(account: SipAccount): Boolean = resolveEndpointsForAccount(account).isNotEmpty()

    fun resolveCurrencySymbol(account: SipAccount): String {
        if (account.currencySymbol.isNotBlank()) return account.currencySymbol.trim()
        val host = normalizeHost(account.domain)
        return when {
            host in AMARIP_HOSTS || host.endsWith(".amarip.net") ||
                host in WEBVOICE_HOSTS || host.endsWith(".webvoice.net") -> "৳"
            else -> "$"
        }
    }

    suspend fun fetchBalance(account: SipAccount): String? = withContext(Dispatchers.IO) {
        val endpoints = resolveEndpointsForAccount(account)
        if (endpoints.isEmpty()) return@withContext null

        val username = account.username.trim()
        val password = account.password.trim()
        if (username.isBlank() || password.isBlank()) return@withContext null

        for (urlString in endpoints) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "Voxa/2.0 (Android)")
                    doOutput = true
                    connectTimeout = 10_000
                    readTimeout = 10_000
                }

                val payload = JSONObject().apply {
                    put("username", username)
                    put("password", password)
                }
                conn.outputStream.use { os ->
                    os.write(payload.toString().toByteArray(Charsets.UTF_8))
                }

                val code = conn.responseCode
                if (code in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val parsed = parseBalanceText(body)
                    if (!parsed.isNullOrBlank()) {
                        return@withContext parsed
                    }
                } else {
                    Log.w(TAG, "Balance endpoint $urlString returned HTTP $code")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Balance fetch failed at $urlString: ${e.message}")
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }
        null
    }

    internal fun parseBalanceText(jsonBody: String): String? {
        return try {
            val json = JSONObject(jsonBody)
            val dataObj = json.optJSONObject("data")
            val clientObj = dataObj?.optJSONObject("client")
            clientObj?.optString("balance_text")?.ifBlank { null }
                ?: dataObj?.optString("balance_text")?.ifBlank { null }
                ?: json.optString("balance_text")?.ifBlank { null }
                ?: clientObj?.optString("balance")?.ifBlank { null }
                ?: dataObj?.optString("balance")?.ifBlank { null }
                ?: json.optString("balance")?.ifBlank { null }
        } catch (_: Exception) {
            null
        }
    }
}

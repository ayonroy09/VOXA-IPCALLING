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
            .lowercase()
            .removePrefix("sips:")
            .removePrefix("sip:")
            .substringBefore(";")
            .substringBefore(":")
            .trim()
    }

    /**
     * Resolves the strictly authorized balance API endpoint(s) for [account].
     * Returns an empty list for unrecognized providers (zero credential leakage).
     */
    fun resolveEndpointsForAccount(account: SipAccount): List<String> {
        if (!account.balanceEnabled) return emptyList()

        val customUrl = account.balanceApiUrl.trim()
        if (customUrl.isNotBlank()) {
            // Require valid HTTPS URL with a real host for custom balance APIs
            val validHttps = customUrl.startsWith("https://", ignoreCase = true) &&
                runCatching { URL(customUrl).host?.isNotBlank() == true }.getOrDefault(false)
            return if (validHttps) listOf(customUrl) else emptyList()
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
                    instanceFollowRedirects = false
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "Voxa/${com.voxa.sip.BuildConfig.VERSION_NAME} (Android)")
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
                    runCatching { conn.errorStream?.use { it.readBytes() } }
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

    private fun JSONObject.nonNullString(key: String): String? {
        if (isNull(key)) return null
        val value = optString(key, "").trim()
        return value.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }

    internal fun parseBalanceText(jsonBody: String): String? {
        return try {
            val json = JSONObject(jsonBody)
            val dataObj = json.optJSONObject("data")
            val clientObj = dataObj?.optJSONObject("client")
            clientObj?.nonNullString("balance_text")
                ?: dataObj?.nonNullString("balance_text")
                ?: json.nonNullString("balance_text")
                ?: clientObj?.nonNullString("balance")
                ?: dataObj?.nonNullString("balance")
                ?: json.nonNullString("balance")
        } catch (_: Exception) {
            null
        }
    }
}

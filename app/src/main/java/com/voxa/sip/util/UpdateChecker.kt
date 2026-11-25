package com.voxa.sip.util

import android.util.Log
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL

object UpdateChecker {
    private const val TAG = "UpdateChecker"
    // Latest-release API for this project's GitHub repository
    private const val GITHUB_API_URL = "https://api.github.com/repos/ayonroy09/VOXA-IPCALLING/releases/latest"

    data class GitHubRelease(
        @SerializedName("tag_name") val tagName: String,
        @SerializedName("html_url") val htmlUrl: String,
        @SerializedName("body") val body: String?
    )

    suspend fun checkForUpdates(currentVersion: String): GitHubRelease? = withContext(Dispatchers.IO) {
        if (GITHUB_API_URL.isBlank()) return@withContext null
        try {
            val json = URL(GITHUB_API_URL).readText()
            val release = Gson().fromJson(json, GitHubRelease::class.java)
            if (release != null && isNewerVersion(currentVersion, release.tagName)) {
                return@withContext release
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to check for updates: ${e.message}")
        }
        null
    }

    /**
     * Robust semantic version comparison supporting tags like "v2.1.0", "release-2.1.0-beta.1", "2.0.0".
     */
    internal fun isNewerVersion(current: String, latest: String): Boolean {
        val currParts = parseSemVer(current)
        val lateParts = parseSemVer(latest)
        val maxLen = maxOf(currParts.size, lateParts.size)
        for (i in 0 until maxLen) {
            val c = currParts.getOrElse(i) { 0 }
            val l = lateParts.getOrElse(i) { 0 }
            if (l > c) return true
            if (l < c) return false
        }
        // Same numeric triple: stable release beats pre-release (e.g. 2.0.0 > 2.0.0-beta.1)
        val currPre = current.contains('-')
        val latePre = latest.contains('-')
        return currPre && !latePre
    }

    private fun parseSemVer(raw: String): List<Int> {
        val core = raw.trim()
            .substringBefore('-')
            .substringBefore('+')
        val match = Regex("""(\d+(?:\.\d+)*)""").find(core) ?: return emptyList()
        return match.groupValues[1].split('.').mapNotNull { it.toIntOrNull() }
    }
}

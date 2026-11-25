package com.voxa.sip

import android.app.Application
import com.voxa.sip.data.repository.AccountRepository
import com.voxa.sip.service.SipService
import com.voxa.sip.service.TelecomHelper
import com.voxa.sip.util.AppIconHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class VoxaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        android.util.Log.d("VoxaApp", "Application.onCreate")

        // Note: Do NOT unconditionally call startForegroundService() from Application.onCreate()
        // because Android 12–16 throws ForegroundServiceStartNotAllowedException when the process
        // is cold-started in the background (e.g., BootReceiver, CallRedirectionService, Telecom).
        // MainActivity starts SipService when entering foreground, and VoxaPushReceiver/SipConnectionService
        // wake it safely on demand.

        // Load PJSIP native library
        try {
            System.loadLibrary("pjsua2")
        } catch (e: Throwable) {
            android.util.Log.e("VoxaApp", "Failed to load pjsua2: ${e.message}", e)
        }

        // Emergency check for disabled launcher activity
        try {
            AppIconHelper.forceEnableMainActivity(this)
        } catch (e: Throwable) {
            android.util.Log.e("VoxaApp", "Failed to force enable MainActivity: ${e.message}", e)
        }

        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            val repo = AccountRepository(this@VoxaApplication)

            // Register Android Telecom PhoneAccount matching the user's integration mode + SIP identity
            try {
                val mode = repo.callIntegrationMode.first()
                val syncLog = repo.syncSystemCallLog.first()
                val accs = repo.savedAccounts.first()
                val activeAcc = accs.firstOrNull { it.isEnabled && it.isDefault }
                    ?: accs.firstOrNull { it.isEnabled }
                val sipUri = activeAcc?.let { "${it.username}@${it.domain}" }
                TelecomHelper.registerPhoneAccount(
                    context = this@VoxaApplication,
                    mode = mode,
                    syncCallLog = syncLog,
                    accountLabel = activeAcc?.displayName,
                    sipAddress = sipUri
                )
            } catch (e: Throwable) {
                android.util.Log.e("VoxaApp", "Failed to register phone account: ${e.message}", e)
            }

            // Sync icon alias on startup
            try {
                val currentAlias = repo.appIconAlias.first()
                if (currentAlias != "Default") {
                    AppIconHelper.setAppIcon(this@VoxaApplication, currentAlias)
                }
            } catch (e: Throwable) {
                android.util.Log.w("VoxaApp", "Failed to sync icon alias: ${e.message}")
            }
        }
    }
}

package com.voxa.sip.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voxa.sip.ui.SipViewModel
import com.voxa.sip.ui.components.VoxaTopBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacyPolicyScreen(
    vm: SipViewModel,
    onBack: () -> Unit = {},
    onOpenDrawer: (() -> Unit)? = null
) {
    val accounts by vm.accounts.collectAsState()

    Scaffold(
        topBar = { VoxaTopBar(accounts = accounts, vm = vm, title = "Privacy Policy", onBack = onBack) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text(
                text = "Voxa Privacy & Security Policy",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )

            Spacer(Modifier.height(16.dp))

            PrivacySection(
                title = "Local-First Architecture",
                content = "Voxa has no accounts, no sign-in, no advertising, no analytics and no tracking. There is no Voxa server: your SIP accounts, call history and recordings stay on your device, encrypted with your phone's hardware."
            )
            PrivacySection(
                title = "Hardware-Backed Credential Security",
                content = "SIP and TURN passwords are encrypted at rest using AndroidKeyStore AES-256-GCM. Exported account backups are encrypted with your chosen passphrase using PBKDF2-HMAC-SHA256 + AES-256-GCM — without the passphrase nobody, including Voxa, can read them."
            )
            PrivacySection(
                title = "Strict Balance API Isolation",
                content = "Voxa never transmits your SIP credentials to third-party servers. Live balance checks are strictly limited to verified provider hosts matching your configured SIP domain or an explicit HTTPS URL you enter."
            )
            PrivacySection(
                title = "What Leaves Your Device",
                content = "Only what calling itself needs: registration and call traffic go to your own SIP provider; the optional update check queries GitHub's public releases API; and with Google Phone integration, call details are shared with Android's Telecom stack and your default Phone app so they can ring the call. Nothing else is sent anywhere."
            )
            PrivacySection(
                title = "Call Encryption & Emergency Safety",
                content = "Voxa supports TLS 1.2 signaling encryption and SDES-SRTP media encryption with optional mandatory fail-closed enforcement. Emergency numbers always bypass SIP call redirection to route directly over your cellular network."
            )
            PrivacySection(
                title = "Call Recordings",
                content = "Any call recording you start stays saved locally on your device inside your private Recordings folder and is only shared if you explicitly choose to share it."
            )
            PrivacySection(
                title = "Permissions",
                content = "Microphone enables voice calls, Contacts displays caller names/photos, Phone/Telecom enables Google Phone integration, Bluetooth routes headset audio, and Notifications deliver call alerts. Revoke any of them in Android settings; only the related feature stops."
            )

            Spacer(Modifier.height(24.dp))
            Text(
                text = "Voxa ${com.voxa.sip.BuildConfig.VERSION_NAME} • Local Privacy Standard • Updated December 2026",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}

@Composable
fun PrivacySection(title: String, content: String) {
    Column(modifier = Modifier.padding(vertical = 8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.secondary
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = content,
            style = MaterialTheme.typography.bodyMedium,
            lineHeight = 20.sp
        )
    }
}

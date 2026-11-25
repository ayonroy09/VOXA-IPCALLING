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
                content = "Voxa runs entirely on your Android device with no analytics, no ad SDKs, and no mandatory cloud sign-in. Your SIP accounts, call history, and recordings stay on your device."
            )
            PrivacySection(
                title = "Hardware-Backed Credential Security",
                content = "SIP and TURN passwords are encrypted at rest using AndroidKeyStore AES-256-GCM. Exported account backups are encrypted with your chosen passphrase using PBKDF2-HMAC-SHA256 + AES-256-GCM."
            )
            PrivacySection(
                title = "Strict Balance API Isolation",
                content = "Voxa never transmits your SIP credentials to third-party servers. Live balance checks are strictly limited to verified provider hosts matching your configured SIP domain or an explicit HTTPS URL you enter."
            )
            PrivacySection(
                title = "Call Encryption & Emergency Safety",
                content = "Voxa supports TLS 1.2 signaling encryption and SDES-SRTP media encryption with optional mandatory fail-closed enforcement. Emergency numbers always bypass SIP call redirection to route directly over your cellular network."
            )
            PrivacySection(
                title = "Permissions",
                content = "Microphone enables voice calls, Contacts displays caller names/photos, Phone/Telecom enables Google Phone integration, Bluetooth Connect routes headset audio, and Notifications deliver call alerts."
            )

            Spacer(Modifier.height(24.dp))
            Text(
                text = "Voxa v2.0 • Local Privacy Standard",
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

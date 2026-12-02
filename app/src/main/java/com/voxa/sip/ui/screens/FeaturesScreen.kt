package com.voxa.sip.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voxa.sip.NavDest
import com.voxa.sip.ui.SipViewModel
import com.voxa.sip.ui.components.VoxaTopBar
import com.voxa.sip.ui.theme.VoxaAmber
import com.voxa.sip.data.model.CallIntegrationMode
import com.voxa.sip.data.model.SrtpMode
import com.voxa.sip.data.model.Transport
import com.voxa.sip.ui.theme.VoxaEmerald
import com.voxa.sip.ui.theme.VoxaTeal

private data class FeatureGuideItem(
    val title: String,
    val badge: String,
    val description: String,
    val icon: ImageVector,
    val accent: Color,
    val actionLabel: String? = null,
    val targetRoute: String? = null,
    val liveStatus: String? = null
)

@Composable
fun FeaturesScreen(
    vm: SipViewModel,
    onBack: () -> Unit = {},
    onNavigate: (String) -> Unit = {}
) {
    val accounts by vm.accounts.collectAsState()
    val integrationMode by vm.callIntegrationMode.collectAsState()

    // Live status computed from real app state — plain English, no jargon.
    val googlePhoneActive = integrationMode == CallIntegrationMode.SYSTEM_DIALER
    val encryptionOn = accounts.any {
        it.transport == Transport.TLS && it.srtpMode != SrtpMode.DISABLED
    }

    val features = listOf(
        FeatureGuideItem(
            title = "The Soft Dial Interface",
            badge = "New in 4.5.0",
            description = "A calmer redesign: warm paper instead of screen-white, one forest accent for anything live, and a raised soft-key shape on the keypad, the call button and the navigation dock. Your line and its status now sit at the top of Recents with one obvious way to call.",
            icon = Icons.Default.AutoAwesome,
            accent = VoxaEmerald,
            actionLabel = "Customize Look",
            targetRoute = NavDest.ThemeSettings.route
        ),
        FeatureGuideItem(
            title = "Use Inside Your Built-in Phone App",
            badge = "Experimental",
            description = "Optionally make and receive internet calls from your phone's regular dialer, complete with Bluetooth, car audio, and call history. This integration is off by default and experimental — leave it off if you see odd behaviour in the system dialer. Emergency numbers always go through your SIM card automatically.",
            icon = Icons.Default.PhoneInTalk,
            accent = VoxaTeal,
            actionLabel = "Set Up Phone Integration",
            targetRoute = NavDest.CallIntegration.route,
            liveStatus = if (googlePhoneActive) "Active — Voxa answers in your phone app" else "Not set up yet"
        ),
        FeatureGuideItem(
            title = "Private, Encrypted Calling",
            badge = "Privacy",
            description = "Voxa automatically protects your voice and call details when your provider supports it. Tap the security badge during any call to check if your line is encrypted.",
            icon = Icons.Default.Lock,
            accent = VoxaEmerald,
            actionLabel = "Manage Accounts",
            targetRoute = NavDest.Accounts.route,
            liveStatus = if (encryptionOn) "Protected — encrypted calls on" else "Add a secure account to turn on"
        ),
        FeatureGuideItem(
            title = "All-Day Battery Optimization",
            badge = "Low Power",
            description = "Voxa lets your phone sleep deeply when you aren't on a call — no constant background battery drain. Choose between Max Battery Saver, Balanced, or Strongest Connection anytime.",
            icon = Icons.Default.BatterySaver,
            accent = Color(0xFF22C55E),
            actionLabel = "Open Power Settings",
            targetRoute = NavDest.Settings.route
        ),
        FeatureGuideItem(
            title = "Instant Incoming Call Wake",
            badge = "Reliable Alerts",
            description = "Wake your phone instantly when someone calls, even while locked or in sleep mode. Supports push wake-ups and lock-screen full-screen call alerts.",
            icon = Icons.Default.NotificationsActive,
            accent = VoxaAmber,
            actionLabel = "Configure Alerts",
            targetRoute = NavDest.Settings.route
        ),
        FeatureGuideItem(
            title = "Live Account Balance",
            badge = "Built-In",
            description = "See your remaining balance right in the top bar for supported providers like AmarIP and WebVoice — tap the balance pill anytime to refresh.",
            icon = Icons.Default.AccountBalanceWallet,
            accent = Color(0xFF38BDF8),
            actionLabel = "Add or Edit Accounts",
            targetRoute = NavDest.Accounts.route
        ),
        FeatureGuideItem(
            title = "One-Tap & Auto Call Recording",
            badge = "Audio",
            description = "Record any important call manually from the call screen or turn on automatic recording. All recordings stay saved privately on your device.",
            icon = Icons.Default.Mic,
            accent = Color(0xFFF43F5E),
            actionLabel = "Open Recordings",
            targetRoute = NavDest.Recordings.route
        ),
        FeatureGuideItem(
            title = "Encrypted Account Backups",
            badge = "Safe Move",
            description = "Switching phones? Export your calling accounts into a password-locked backup file and restore them in seconds without typing passwords again.",
            icon = Icons.Default.CloudDone,
            accent = Color(0xFFA855F7),
            actionLabel = "Backup & Restore",
            targetRoute = NavDest.Accounts.route
        ),
        FeatureGuideItem(
            title = "Custom Dialpad & Material Themes",
            badge = "Personalize",
            description = "Switch between Grid, Rounded, and Rotary Ring keypads, plus Dark, Light, Obsidian Glass, Quartz Glass, and Dynamic Wallpaper themes.",
            icon = Icons.Default.Palette,
            accent = Color(0xFFEC4899),
            actionLabel = "Customize Look",
            targetRoute = NavDest.ThemeSettings.route
        ),
        FeatureGuideItem(
            title = "Dialpad Styles",
            badge = "Keypad",
            description = "Pick the keypad layout that feels fastest for your thumb — classic Grid, floating Rounded pills, or a circular Ring layout.",
            icon = Icons.Default.Dialpad,
            accent = Color(0xFF6366F1),
            actionLabel = "Try Dialpad Styles",
            targetRoute = NavDest.DialpadStyle.route
        )
    )

    Scaffold(
        topBar = {
            VoxaTopBar(accounts = accounts, vm = vm, title = "Features & Guide", onBack = onBack)
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                // Material 3 Expressive Hero Card
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = Color.Transparent,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(28.dp))
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        VoxaEmerald.copy(alpha = 0.22f),
                                        VoxaTeal.copy(alpha = 0.18f),
                                        MaterialTheme.colorScheme.surface
                                    )
                                )
                            )
                            .padding(20.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = VoxaEmerald.copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, VoxaEmerald.copy(alpha = 0.4f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = VoxaEmerald,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "VOXA 4.5.0",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = VoxaEmerald
                                    )
                                }
                            }
                            Text(
                                text = "Everything Voxa Can Do",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Simple, clear calling over Wi-Fi or mobile data — explained without technical jargon. Tap any card below to jump straight to that setting.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            items(features) { item ->
                FeatureGuideCard(
                    item = item,
                    onClick = item.targetRoute?.let { route -> { onNavigate(route) } }
                )
            }

            item {
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun FeatureGuideCard(
    item: FeatureGuideItem,
    onClick: (() -> Unit)?
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)),
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(item.accent.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = item.accent,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(2.dp))
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = item.accent.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = item.badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = item.accent,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Text(
                text = item.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (item.liveStatus != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val active = item.liveStatus.startsWith("Active") || item.liveStatus.startsWith("Protected") || item.liveStatus.startsWith("On")
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (active) VoxaEmerald else MaterialTheme.colorScheme.outline)
                    )
                    Text(
                        text = item.liveStatus,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (active) VoxaEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (item.actionLabel != null && onClick != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    Text(
                        text = item.actionLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = item.accent
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = item.accent,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

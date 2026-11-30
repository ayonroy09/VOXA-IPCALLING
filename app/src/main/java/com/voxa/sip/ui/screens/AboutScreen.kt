package com.voxa.sip.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.voxa.sip.R
import com.voxa.sip.ui.SipViewModel
import com.voxa.sip.ui.components.VoxaTopBar
import com.voxa.sip.ui.theme.VoxaEmerald

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    vm: SipViewModel,
    onBack: () -> Unit = {},
    onOpenDrawer: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val accounts by vm.accounts.collectAsState()

    val currentVersion = remember {
        try { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "2.0.0" }
        catch (_: Exception) { "2.0.0" }
    }

    val appIconBitmap = remember(context) {
        try {
            val drawable = androidx.core.content.ContextCompat.getDrawable(context, R.mipmap.ic_launcher)
            if (drawable != null) {
                val width = if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else 200
                val height = if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else 200
                val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bitmap)
                drawable.setBounds(0, 0, width, height)
                drawable.draw(canvas)
                bitmap.asImageBitmap()
            } else null
        } catch (_: Exception) { null }
    }

    Scaffold(
        topBar = { VoxaTopBar(accounts = accounts, vm = vm, title = "About Voxa", onBack = onBack) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (appIconBitmap != null) {
                Image(bitmap = appIconBitmap, contentDescription = "Voxa", modifier = Modifier.size(92.dp))
            } else {
                Icon(Icons.Default.Call, contentDescription = "Voxa", modifier = Modifier.size(92.dp), tint = MaterialTheme.colorScheme.primary)
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Voxa 4.4", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
                Text(
                    text = "Version $currentVersion • Clear, Private Internet Calling",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }

            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    AboutFeatureRow(Icons.Default.Lock, "Private, Encrypted Calls", "Protects your voice automatically and lets you inspect call security with one tap.")
                    AboutFeatureRow(Icons.Default.PhoneInTalk, "Built-in Phone App Integration (Experimental)", "Optionally place and answer Voxa calls inside Google Phone. Off by default; emergency numbers always use your SIM.")
                    AboutFeatureRow(Icons.Default.Security, "All-Day Battery & Safe Vault", "Zero idle wake locks, hardware-encrypted account storage, and password-locked backups.")
                    AboutFeatureRow(Icons.Default.AccountBalance, "Live Balance & Push Wake", "Fetch your prepaid balance from your provider on demand, and wake instantly for incoming calls.")
                    AboutFeatureRow(Icons.Default.Palette, "The Signal Design System", "One jade accent on warm neutral surfaces, a labelled navigation dock, wide dialpad tiles, and light, dark and glass themes.")
                }
            }

            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("What's new in 4.4", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "• New look: the \"Signal\" redesign — jade accent, warm neutrals, a labelled navigation dock and wide dialpad keys\n" +
                        "• One design-token layer now drives colour, spacing, radii, elevation and motion\n" +
                        "• Fixed: random crashes and the app closing by itself after an update (database repair, schema v4)\n" +
                        "• Fixed: a corrupt settings file no longer crash-loops the app\n" +
                        "• Status colours now stay readable in every theme (light, dark and both glass looks)\n" +
                        "• Google Phone integration is now an optional experimental setting",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun AboutFeatureRow(icon: ImageVector, title: String, subtitle: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = VoxaEmerald, modifier = Modifier.size(22.dp).padding(top = 2.dp))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

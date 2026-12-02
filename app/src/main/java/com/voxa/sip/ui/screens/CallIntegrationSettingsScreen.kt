package com.voxa.sip.ui.screens

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.voxa.sip.data.model.CallIntegrationMode
import com.voxa.sip.data.model.RedirectionBehavior
import com.voxa.sip.service.TelecomHelper
import com.voxa.sip.ui.SipViewModel
import com.voxa.sip.ui.components.VoxaTopBar
import com.voxa.sip.ui.theme.VoxaAmber
import com.voxa.sip.ui.theme.VoxaEmerald

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallIntegrationSettingsScreen(
    vm: SipViewModel,
    onBack: () -> Unit = {}
) {
    val context = LocalContext.current
    val accounts by vm.accounts.collectAsState()
    val integrationMode by vm.callIntegrationMode.collectAsState()
    val redirectionBehavior by vm.redirectionBehavior.collectAsState()
    val redirectionPrefixes by vm.redirectionPrefixes.collectAsState()
    val syncSystemCallLog by vm.syncSystemCallLog.collectAsState()

    var prefixInput by remember(redirectionPrefixes) { mutableStateOf(redirectionPrefixes) }
    var refreshTick by remember { mutableIntStateOf(0) }

    // Re-query Telecom state when the user returns from system settings, so the
    // "Not enabled yet" chip flips to "Enabled" the moment they come back.
    LifecycleResumeEffect(Unit) {
        refreshTick++
        onPauseOrDispose { }
    }

    val isSystemAccountEnabled = remember(refreshTick, integrationMode) {
        TelecomHelper.isSystemPhoneAccountEnabled(context)
    }

    val isCallRedirectionHeld = remember(refreshTick, integrationMode) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val rm = context.getSystemService(Context.ROLE_SERVICE) as? RoleManager
                rm?.isRoleHeld(RoleManager.ROLE_CALL_REDIRECTION) == true
            } catch (_: Throwable) { false }
        } else false
    }

    val missingPermissions = remember(refreshTick) {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        perms.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshTick++
    }

    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshTick++
    }

    // The dialer-label check needs READ_PHONE_STATE; ask for it here instead of leaving the
    // SIM-name warning silently unavailable.
    val phoneStateGranted = ContextCompat.checkSelfPermission(
        context, Manifest.permission.READ_PHONE_STATE
    ) == PackageManager.PERMISSION_GRANTED
    androidx.compose.runtime.LaunchedEffect(refreshTick, integrationMode) {
        if (integrationMode != CallIntegrationMode.DISABLED && !phoneStateGranted) {
            permissionLauncher.launch(arrayOf(Manifest.permission.READ_PHONE_STATE))
        }
    }

    Scaffold(
        topBar = {
            VoxaTopBar(accounts = accounts, vm = vm, title = "Google Phone Integration (Experimental)", onBack = onBack)
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = VoxaAmber.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "Experimental feature",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = VoxaAmber
                        )
                        Text(
                            "Handing your calls to your phone's built-in dialer (Google Phone) is an experimental integration. On some phones it causes one-way audio, a silent microphone or dialer glitches. If a call ever connects with no sound, switch back to \"Direct Mode\" — Voxa's own call screen is the recommended way to use Voxa.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            item {
                val setupComplete = isSystemAccountEnabled && missingPermissions.isEmpty()
                val badgeColor = if (setupComplete) VoxaEmerald else VoxaAmber
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = badgeColor.copy(alpha = 0.16f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            if (setupComplete) Icons.Default.CheckCircle else Icons.Default.Warning,
                            contentDescription = null,
                            tint = badgeColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (setupComplete) "Ready — calls are answered in Google Phone"
                            else "Action needed — finish setup below",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = badgeColor
                        )
                    }
                }
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "How this works",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "When someone calls your internet number, your phone's usual Phone app rings — " +
                                "the same screen you answer mobile calls with. Just tap Answer like always. " +
                                "No extra steps, and you'll never miss a call: if the Phone app can't take it, " +
                                "Voxa shows its own incoming-call screen instead.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "One-time setup: enable Voxa as a Calling Account so your Phone app knows to ring.",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.PhoneInTalk, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                "Native Android Dialer Status",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        StatusCheckRow(
                            label = "Google Phone Calling Account",
                            ok = isSystemAccountEnabled,
                            okText = "Enabled in System Settings",
                            warnText = "Not enabled yet"
                        )
                        StatusCheckRow(
                            label = "Call Redirection Role (Android 10+)",
                            ok = isCallRedirectionHeld,
                            okText = "Active",
                            warnText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) "Not granted" else "Requires Android 10+"
                        )
                        StatusCheckRow(
                            label = "Telephony & Bluetooth Permissions",
                            ok = missingPermissions.isEmpty(),
                            okText = "All granted",
                            warnText = "${missingPermissions.size} permission(s) missing"
                        )

                        Spacer(Modifier.height(4.dp))

                        val isVoxaDefault = remember(refreshTick, integrationMode) {
                            TelecomHelper.isVoxaDefaultOutgoingAccount(context)
                        }
                        if (TelecomHelper.shouldWarnSimIsDefault(isSystemAccountEnabled, isVoxaDefault)) {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = VoxaAmber.copy(alpha = 0.12f)
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        "Why calls may show your SIM operator's name",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        "Your Phone app places calls through the account set as its " +
                                            "default — right now that is your SIM, so the call screen " +
                                            "shows the SIM operator's name even when Voxa handles the call. " +
                                            "To label calls with Voxa, set it as default: Phone app → " +
                                            "Settings → Calling accounts → Make default.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    TelecomHelper.registerPhoneAccount(context, integrationMode, syncSystemCallLog)
                                    val opened = TelecomHelper.openCallingAccountsSettings(context)
                                    if (!opened) {
                                        Toast.makeText(context, "Open Phone app → Settings → Calling accounts", Toast.LENGTH_LONG).show()
                                    }
                                    refreshTick++
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.SettingsPhone, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Calling Accounts")
                            }

                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                OutlinedButton(
                                    onClick = {
                                        try {
                                            val rm = context.getSystemService(Context.ROLE_SERVICE) as RoleManager
                                            if (rm.isRoleAvailable(RoleManager.ROLE_CALL_REDIRECTION)) {
                                                roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_REDIRECTION))
                                            } else {
                                                Toast.makeText(context, "Call redirection role unavailable on this device", Toast.LENGTH_SHORT).show()
                                            }
                                        } catch (e: Exception) {
                                            Toast.makeText(context, "Unable to request role: ${e.message}", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Set Redirect Role")
                                }
                            }
                        }

                        if (missingPermissions.isNotEmpty()) {
                            FilledTonalButton(
                                onClick = { permissionLauncher.launch(missingPermissions.toTypedArray()) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Grant Missing Permissions")
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    "Integration Mode",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            items(CallIntegrationMode.entries.size) { idx ->
                val mode = CallIntegrationMode.entries[idx]
                val selected = integrationMode == mode
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .border(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                            shape = RoundedCornerShape(14.dp)
                        )
                        .clickable {
                            vm.setCallIntegrationMode(context, mode)
                            refreshTick++
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(mode.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text(mode.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { vm.setSyncSystemCallLog(context, !syncSystemCallLog) }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Sync SIP Calls to System Call Log", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                "Show Voxa calls inside Google Phone Recents for 1-tap callback",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(checked = syncSystemCallLog, onCheckedChange = { vm.setSyncSystemCallLog(context, it) })
                    }
                }
            }

            if (integrationMode == CallIntegrationMode.CALL_REDIRECTION) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "Outgoing Call Redirection Behavior",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                "Emergency numbers (999, 911, 112, etc.) ALWAYS bypass SIP redirection and dial directly over your cellular network.",
                                style = MaterialTheme.typography.bodySmall,
                                color = VoxaEmerald
                            )

                            RedirectionBehavior.entries.forEach { behavior ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { vm.setRedirectionBehavior(behavior) }
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(selected = redirectionBehavior == behavior, onClick = null)
                                    Spacer(Modifier.width(8.dp))
                                    Column {
                                        Text(behavior.title, fontWeight = FontWeight.Medium)
                                        Text(behavior.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }

                            if (redirectionBehavior == RedirectionBehavior.PREFIX_RULES_ONLY) {
                                OutlinedTextField(
                                    value = prefixInput,
                                    onValueChange = {
                                        prefixInput = it
                                        vm.setRedirectionPrefixes(it)
                                    },
                                    label = { Text("Intercept Prefixes (comma-separated)") },
                                    placeholder = { Text("+880,01,096") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusCheckRow(label: String, ok: Boolean, okText: String, warnText: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = (if (ok) VoxaEmerald else VoxaAmber).copy(alpha = 0.16f)
        ) {
            Text(
                text = if (ok) okText else warnText,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (ok) VoxaEmerald else VoxaAmber,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

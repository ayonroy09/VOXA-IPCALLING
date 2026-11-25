package com.voxa.sip.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowInsetsControllerCompat
import com.voxa.sip.data.model.BUILT_IN_PROVIDER_PRESETS
import com.voxa.sip.data.model.DEFAULT_ENABLED_CODECS
import com.voxa.sip.data.model.RegStatus
import com.voxa.sip.data.model.SipAccount
import com.voxa.sip.data.model.SrtpMode
import com.voxa.sip.data.model.Transport
import com.voxa.sip.ui.SipViewModel
import com.voxa.sip.ui.components.RegStatusIndicator
import com.voxa.sip.ui.components.VoxaTopBar
import com.voxa.sip.ui.theme.VoxaEmerald
import com.voxa.sip.ui.theme.VoxaTeal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(
    vm: SipViewModel,
    onBack: () -> Unit = {},
    onOpenDrawer: (() -> Unit)? = null
) {
    val accounts by vm.accounts.collectAsState()
    val defaultDomain by vm.defaultDomain.collectAsState()
    var editingAccount by remember { mutableStateOf<SipAccount?>(null) }
    var showEditSheet by remember { mutableStateOf(false) }

    // Encrypted backup/restore dialog state
    var backupDialogMode by remember { mutableStateOf<String?>(null) } // "export" | "import"
    var pendingImportPayload by remember { mutableStateOf<String?>(null) }
    var pendingExportPassphrase by remember { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val exportDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val pass = pendingExportPassphrase
        pendingExportPassphrase = null
        if (uri == null || pass.isNullOrBlank()) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val payload = withContext(Dispatchers.IO) { vm.exportEncryptedBackup(pass) }
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(payload.toByteArray(Charsets.UTF_8))
                    }
                }
                Toast.makeText(context, "Encrypted backup saved", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, "Backup failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val importDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }
                if (text.isNullOrBlank()) {
                    Toast.makeText(context, "Selected backup file is empty", Toast.LENGTH_SHORT).show()
                } else {
                    pendingImportPayload = text
                    backupDialogMode = "import"
                }
            } catch (e: Exception) {
                Toast.makeText(context, "Unable to read file: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    if (backupDialogMode != null) {
        val isExport = backupDialogMode == "export"
        var passphrase by remember { mutableStateOf("") }
        var showPass by remember { mutableStateOf(false) }
        var errorText by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = {
                backupDialogMode = null
                pendingImportPayload = null
            },
            icon = { Icon(Icons.Default.Lock, contentDescription = null, tint = VoxaEmerald) },
            title = { Text(if (isExport) "Export Encrypted Backup" else "Restore Encrypted Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (isExport) {
                            "Your SIP accounts will be encrypted with PBKDF2-HMAC-SHA256 + AES-256-GCM. Enter a passphrase (min 6 characters)."
                        } else {
                            "Enter the passphrase used when creating this .voxabackup file."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it; errorText = null },
                        label = { Text("Backup Passphrase") },
                        singleLine = true,
                        isError = errorText != null,
                        supportingText = errorText?.let { msg -> { Text(msg) } },
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPass = !showPass }) {
                                Icon(if (showPass) Icons.Default.VisibilityOff else Icons.Default.Visibility, null)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (passphrase.length < 6) {
                            errorText = "Passphrase must be at least 6 characters"
                            return@Button
                        }
                        if (isExport) {
                            pendingExportPassphrase = passphrase
                            backupDialogMode = null
                            exportDocLauncher.launch("voxa-accounts.voxabackup")
                        } else {
                            val raw = pendingImportPayload ?: return@Button
                            scope.launch {
                                try {
                                    val count = withContext(Dispatchers.IO) {
                                        vm.importEncryptedBackup(raw, passphrase)
                                    }
                                    backupDialogMode = null
                                    pendingImportPayload = null
                                    Toast.makeText(context, "Restored $count account(s)", Toast.LENGTH_SHORT).show()
                                } catch (_: Exception) {
                                    errorText = "Wrong passphrase or corrupted backup file"
                                }
                            }
                        }
                    }
                ) {
                    Text(if (isExport) "Export" else "Restore")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        backupDialogMode = null
                        pendingImportPayload = null
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    Scaffold(
        topBar = {
            VoxaTopBar(accounts = accounts, vm = vm, title = "SIP Accounts", onBack = onBack)
        },
        bottomBar = {},
        floatingActionButton = {}
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 28.dp)
        ) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            editingAccount = null
                            showEditSheet = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Add Account")
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { backupDialogMode = "export" },
                            enabled = accounts.isNotEmpty(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Backup")
                        }
                        OutlinedButton(
                            onClick = { importDocLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Restore")
                        }
                    }
                }
            }

            items(accounts, key = { it.id }) { account ->
                AccountSettingsRow(
                    account = account,
                    vm = vm,
                    onEdit = { editingAccount = account; showEditSheet = true },
                    onDelete = { vm.deleteAccount(account.id) },
                    onSetDefault = { vm.setDefaultAccount(account.id) },
                    onToggleEnabled = { vm.saveAccount(account.copy(isEnabled = !account.isEnabled)) }
                )
            }
        }

        if (showEditSheet) {
            AccountEditSheet(
                vm = vm,
                existing = editingAccount,
                defaultDomain = defaultDomain,
                onSave = { account ->
                    vm.saveAccount(account)
                },
                onDismiss = { showEditSheet = false }
            )
        }
    }
}

@Composable
fun AccountSettingsRow(
    account: SipAccount,
    vm: SipViewModel,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onSetDefault: () -> Unit,
    onToggleEnabled: () -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }

    val securityBadge = when {
        account.transport == Transport.TLS && account.srtpMode != SrtpMode.DISABLED -> "TLS · SRTP"
        account.srtpMode == SrtpMode.MANDATORY -> "SRTP Strict"
        account.srtpMode == SrtpMode.OPTIONAL -> "SRTP Opt"
        account.transport == Transport.TLS -> "TLS"
        else -> null
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickableWithRipple { onEdit() }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RegStatusIndicator(accounts = listOf(account), vm = vm, showAccountInfo = account)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            account.displayName,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = if (account.isEnabled) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.outline
                        )
                        if (account.isDefault) {
                            Text(
                                "●",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (securityBadge != null) {
                            val badgeColor = if (account.transport == Transport.TLS && account.srtpMode != SrtpMode.DISABLED) {
                                VoxaEmerald
                            } else {
                                VoxaTeal
                            }
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = badgeColor.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = securityBadge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = badgeColor,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        "${account.username}@${account.domain} • ${account.transport.name}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (account.regStatusText.isNotBlank()) {
                        Text(
                            account.regStatusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (account.regStatus == RegStatus.ERROR) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = account.isEnabled,
                    onCheckedChange = { onToggleEnabled() }
                )

                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Default.MoreVert, null)
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Edit") },
                            onClick = { showMenu = false; onEdit() }
                        )
                        DropdownMenuItem(
                            text = { Text("Set as default") },
                            onClick = { showMenu = false; onSetDefault() }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                            onClick = { showMenu = false; onDelete() }
                        )
                    }
                }
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                modifier = Modifier.padding(start = 40.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AccountEditSheet(
    vm: SipViewModel,
    existing: SipAccount?,
    defaultDomain: String,
    onSave: (SipAccount) -> Unit,
    onDismiss: () -> Unit
) {
    var label by remember { mutableStateOf(existing?.label ?: "") }
    var username by remember { mutableStateOf(existing?.username ?: "") }
    var password by remember { mutableStateOf(existing?.password ?: "") }
    var domain by remember { mutableStateOf(existing?.domain ?: defaultDomain) }
    var proxy by remember { mutableStateOf(existing?.proxy ?: "") }
    var port by remember { mutableStateOf(existing?.port?.toString() ?: "") }
    var transport by remember { mutableStateOf(existing?.transport ?: Transport.UDP) }
    var userManuallySelectedTransport by remember { mutableStateOf(existing != null) }
    var showPass by remember { mutableStateOf(false) }

    // Encryption settings (TLS + SRTP)
    var srtpMode by remember { mutableStateOf(existing?.srtpMode ?: SrtpMode.OPTIONAL) }
    var requireSecureSignaling by remember { mutableStateOf(existing?.requireSecureSignaling ?: false) }
    var tlsVerifyServer by remember { mutableStateOf(existing?.tlsVerifyServer ?: false) }
    var useSipsUri by remember { mutableStateOf(existing?.useSipsUri ?: false) }

    // Advanced NAT & Balance settings
    var showAdvanced by remember { mutableStateOf(false) }
    var enableIce by remember { mutableStateOf(existing?.enableIce ?: false) }
    var enableTurn by remember { mutableStateOf(existing?.enableTurn ?: false) }
    var balanceEnabled by remember { mutableStateOf(existing?.balanceEnabled ?: true) }
    var balanceApiUrl by remember { mutableStateOf(existing?.balanceApiUrl ?: "") }
    var currencySymbol by remember { mutableStateOf(existing?.currencySymbol ?: "") }

    // Inline validation error states
    var usernameError by remember { mutableStateOf(false) }
    var passwordError by remember { mutableStateOf(false) }
    var domainError by remember { mutableStateOf(false) }

    // Save/registration feedback
    var isSaving by remember { mutableStateOf(false) }
    var regStatusText by remember { mutableStateOf<String?>(null) }
    var regStatusError by remember { mutableStateOf(false) }
    var savedAccountId by remember { mutableStateOf<String?>(null) }
    var selectedPresetId by remember { mutableStateOf<String?>(null) }

    val keyboard = LocalSoftwareKeyboardController.current

    val allAccounts by vm.accounts.collectAsState()
    LaunchedEffect(savedAccountId, allAccounts) {
        val id = savedAccountId ?: return@LaunchedEffect
        val live = allAccounts.firstOrNull { it.id == id } ?: return@LaunchedEffect
        when (live.regStatus) {
            RegStatus.REGISTERED -> {
                isSaving = false
                regStatusText = "Registered (200 OK)"
                regStatusError = false
                savedAccountId = null
                onDismiss()
            }
            RegStatus.REGISTERING -> {
                regStatusText = "Registering..."
                regStatusError = false
            }
            RegStatus.ERROR -> {
                isSaving = false
                regStatusText = live.regStatusText.ifBlank {
                    "Registration failed — check username/password"
                }
                regStatusError = true
                savedAccountId = null
            }
            else -> {}
        }
    }

    val savedLabels by vm.repo.savedLabels.collectAsState(initial = emptyList<String>())
    val savedHosts by vm.repo.savedHosts.collectAsState(initial = emptyList<String>())
    val suggestedLabels = listOf("AmarIP", "WebVoice", "Work", "Personal").plus(savedLabels).distinct()
    val suggestedHosts = listOf("sip.amarip.net", "103.129.202.202", "103.170.231.10").plus(savedHosts).distinct()

    LaunchedEffect(domain, proxy, port) {
        if (!userManuallySelectedTransport && existing == null) {
            val isSips = domain.startsWith("sips:", ignoreCase = true) ||
                proxy.startsWith("sips:", ignoreCase = true) ||
                domain.contains("transport=tls", ignoreCase = true) ||
                proxy.contains("transport=tls", ignoreCase = true)
            val isTcp = domain.contains("transport=tcp", ignoreCase = true) ||
                proxy.contains("transport=tcp", ignoreCase = true)
            val parsedPort = port.toIntOrNull()

            transport = when {
                isSips || parsedPort == 5061 -> Transport.TLS
                isTcp -> Transport.TCP
                else -> Transport.UDP
            }
        }
    }

    val glassMode = com.voxa.sip.ui.theme.LocalGlassMode.current
    val isQuartz = glassMode == com.voxa.sip.ui.theme.GlassMode.Quartz
    val isObsidian = glassMode == com.voxa.sip.ui.theme.GlassMode.Obsidian

    val sheetBgColor = when {
        isQuartz -> Color(0xF7FFFFFF)
        isObsidian -> Color(0xF71C1C1E)
        else -> MaterialTheme.colorScheme.surface
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = { BottomSheetDefaults.DragHandle() },
        containerColor = sheetBgColor,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        val view = LocalView.current
        if (!view.isInEditMode) {
            val isLight = sheetBgColor.luminance() > 0.5f
            SideEffect {
                val window = (view.parent as? DialogWindowProvider)?.window
                    ?: (view.context as? android.app.Activity)?.window
                if (window != null) {
                    @Suppress("DEPRECATION")
                    window.navigationBarColor = android.graphics.Color.TRANSPARENT
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        window.isNavigationBarContrastEnforced = false
                    }
                    val insetsController = WindowInsetsControllerCompat(window, window.decorView)
                    insetsController.isAppearanceLightNavigationBars = isLight
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (existing == null) "Add SIP Account" else "Edit Account",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 2.dp)
            )

            // Quick Provider Presets (AmarIP / WebVoice / Custom Encrypted)
            if (existing == null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Quick Provider Presets",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        BUILT_IN_PROVIDER_PRESETS.forEach { preset ->
                            FilterChip(
                                selected = selectedPresetId == preset.id,
                                onClick = {
                                    selectedPresetId = preset.id
                                    if (label.isBlank() || BUILT_IN_PROVIDER_PRESETS.any { it.name == label }) {
                                        label = if (preset.id == "custom_tls") "" else preset.name
                                    }
                                    domain = preset.domain
                                    port = preset.defaultPort?.toString() ?: ""
                                    transport = preset.transport
                                    userManuallySelectedTransport = true
                                    srtpMode = preset.srtpMode
                                    currencySymbol = preset.currencySymbol
                                    balanceEnabled = preset.balanceEnabled
                                    if (preset.transport == Transport.TLS) {
                                        requireSecureSignaling = true
                                    } else {
                                        requireSecureSignaling = false
                                        tlsVerifyServer = false
                                        useSipsUri = false
                                    }
                                    domainError = false
                                },
                                label = { Text(preset.name) }
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text("Display Name (e.g. AmarIP, Work)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            SuggestionChips(suggestions = suggestedLabels, current = label) { label = it }

            OutlinedTextField(
                value = username,
                onValueChange = { username = it; if (it.isNotBlank()) usernameError = false },
                label = { Text("SIP Username *") },
                singleLine = true,
                isError = usernameError,
                supportingText = if (usernameError) {
                    { Text("Username is required") }
                } else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = password,
                onValueChange = { password = it; if (it.isNotBlank()) passwordError = false },
                label = { Text("Password *") },
                singleLine = true,
                isError = passwordError,
                supportingText = if (passwordError) {
                    { Text("Password is required") }
                } else null,
                visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPass = !showPass }) {
                        Icon(if (showPass) Icons.Default.VisibilityOff else Icons.Default.Visibility, null)
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = domain,
                onValueChange = { domain = it; if (it.isNotBlank()) domainError = false },
                label = { Text("SIP Domain / Server *") },
                singleLine = true,
                isError = domainError,
                supportingText = if (domainError) {
                    { Text("Domain is required") }
                } else null,
                modifier = Modifier.fillMaxWidth()
            )
            SuggestionChips(suggestions = suggestedHosts, current = domain) { domain = it }

            OutlinedTextField(
                value = proxy,
                onValueChange = { proxy = it },
                label = { Text("Outbound Proxy (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = port,
                onValueChange = { port = it.filter(Char::isDigit) },
                label = { Text("Port (optional)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )

            // Signaling Transport
            Column {
                Text(
                    text = "Transport",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Transport.entries.forEach { tp ->
                        FilterChip(
                            selected = transport == tp,
                            onClick = {
                                userManuallySelectedTransport = true
                                transport = tp
                                if (tp != Transport.TLS) {
                                    tlsVerifyServer = false
                                    useSipsUri = false
                                }
                            },
                            label = { Text(tp.name) }
                        )
                    }
                }
            }

            // Call Encryption (TLS + SRTP)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = VoxaEmerald,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Call Privacy & Security",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SrtpMode.entries.forEach { mode ->
                            FilterChip(
                                selected = srtpMode == mode,
                                onClick = { srtpMode = mode },
                                label = {
                                    Text(
                                        when (mode) {
                                            SrtpMode.DISABLED -> "Standard"
                                            SrtpMode.OPTIONAL -> "Automatic"
                                            SrtpMode.MANDATORY -> "Always Encrypted"
                                        }
                                    )
                                }
                            )
                        }
                    }

                    Text(
                        text = srtpMode.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (transport == Transport.TLS) {
                        ToggleOptionRow(
                            title = "Verify Server Certificate",
                            subtitle = "Check that the server's security certificate is trusted",
                            checked = tlsVerifyServer,
                            onCheckedChange = { tlsVerifyServer = it }
                        )
                        ToggleOptionRow(
                            title = "Strict Encrypted Links (sips:)",
                            subtitle = "Require encrypted connections end-to-end",
                            checked = useSipsUri,
                            onCheckedChange = { useSipsUri = it }
                        )
                    }

                    if (srtpMode != SrtpMode.DISABLED) {
                        ToggleOptionRow(
                            title = "Require Encrypted Signaling",
                            subtitle = "Protect encryption keys over a secure TLS channel",
                            checked = requireSecureSignaling,
                            onCheckedChange = { requireSecureSignaling = it }
                        )
                    }
                }
            }

            // Collapsible Advanced section: ICE/TURN + Custom Balance API
            Surface(
                onClick = { showAdvanced = !showAdvanced },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "More Options (Strict Networks & Balance)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Icon(
                        imageVector = if (showAdvanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null
                    )
                }
            }

            if (showAdvanced) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ToggleOptionRow(
                        title = "Smart Network Helper (ICE)",
                        subtitle = "Helps audio get through strict Wi-Fi or mobile networks (keep off unless needed)",
                        checked = enableIce,
                        onCheckedChange = {
                            enableIce = it
                            if (!it) enableTurn = false
                        }
                    )
                    ToggleOptionRow(
                        title = "Use Backup Call Relay",
                        subtitle = "Uses the backup relay from Settings if direct audio is blocked",
                        checked = enableTurn,
                        enabled = enableIce,
                        onCheckedChange = { enableTurn = it }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    ToggleOptionRow(
                        title = "Show Live Account Balance",
                        subtitle = "Automatically works for AmarIP & WebVoice, or add your own HTTPS link",
                        checked = balanceEnabled,
                        onCheckedChange = { balanceEnabled = it }
                    )
                    if (balanceEnabled) {
                        OutlinedTextField(
                            value = balanceApiUrl,
                            onValueChange = { balanceApiUrl = it },
                            label = { Text("Custom Balance API URL (HTTPS only)") },
                            placeholder = { Text("HTTPS billing login endpoint") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = currencySymbol,
                            onValueChange = { currencySymbol = it.take(4) },
                            label = { Text("Currency Symbol (optional, e.g. ৳, $)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))

            if (regStatusText != null) {
                Text(
                    text = regStatusText ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (regStatusError) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = { keyboard?.hide(); onDismiss() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        keyboard?.hide()
                        val trimmedUser = username.trim()
                        val trimmedPass = password.trim()
                        val trimmedDomain = domain.trim()
                        usernameError = trimmedUser.isBlank()
                        passwordError = trimmedPass.isBlank()
                        domainError = trimmedDomain.isBlank()
                        if (usernameError || passwordError || domainError) return@Button

                        val currentAccounts = vm.accounts.value
                        val isFirstAccount = existing == null && currentAccounts.isEmpty()
                        val regAccount = (existing ?: SipAccount()).copy(
                            label = label.trim(),
                            username = trimmedUser,
                            password = trimmedPass,
                            domain = trimmedDomain,
                            proxy = proxy.trim(),
                            port = port.trim().toIntOrNull(),
                            transport = transport,
                            isDefault = if (isFirstAccount || (existing == null && currentAccounts.none { it.isDefault })) true else (existing?.isDefault ?: false),
                            codec = existing?.codec,
                            enabledCodecs = existing?.enabledCodecs ?: DEFAULT_ENABLED_CODECS,
                            srtpMode = srtpMode,
                            requireSecureSignaling = requireSecureSignaling,
                            tlsVerifyServer = tlsVerifyServer,
                            useSipsUri = useSipsUri,
                            enableIce = enableIce,
                            enableTurn = enableIce && enableTurn,
                            balanceEnabled = balanceEnabled,
                            balanceApiUrl = balanceApiUrl.trim(),
                            currencySymbol = currencySymbol.trim()
                        )
                        val registrationChanged = existing == null ||
                            existing.username != regAccount.username ||
                            existing.password != regAccount.password ||
                            existing.domain != regAccount.domain ||
                            existing.proxy != regAccount.proxy ||
                            existing.port != regAccount.port ||
                            existing.transport != regAccount.transport ||
                            existing.srtpMode != regAccount.srtpMode ||
                            existing.requireSecureSignaling != regAccount.requireSecureSignaling ||
                            existing.tlsVerifyServer != regAccount.tlsVerifyServer ||
                            existing.useSipsUri != regAccount.useSipsUri ||
                            existing.enableIce != regAccount.enableIce ||
                            existing.enableTurn != regAccount.enableTurn ||
                            existing.regStatus != RegStatus.REGISTERED

                        onSave(regAccount)
                        if (!registrationChanged) {
                            onDismiss()
                        } else {
                            isSaving = true
                            regStatusText = "Registering..."
                            regStatusError = false
                            savedAccountId = regAccount.id
                        }
                    },
                    enabled = !isSaving,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (isSaving) "Saving…" else "Register")
                }
            }
        }
    }
}

@Composable
private fun ToggleOptionRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.5f)
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SuggestionChips(
    suggestions: List<String>,
    current: String,
    onPick: (String) -> Unit
) {
    val filtered = suggestions.filter {
        it.equals(current, ignoreCase = true).not() &&
            (current.isEmpty() || it.contains(current, ignoreCase = true))
    }
    if (filtered.isEmpty()) return
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        filtered.forEach { suggestion ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.clickableWithRipple { onPick(suggestion) }
            ) {
                Text(
                    text = suggestion,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@file:Suppress("OPT_IN_USAGE", "EXPERIMENTAL_API_USAGE", "EXPERIMENTAL_IS_NOT_ENABLED")
package com.voxa.sip.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voxa.sip.data.model.KeypadDesign
import com.voxa.sip.ui.SipViewModel
import com.voxa.sip.ui.components.AccountSelectionDialog
import com.voxa.sip.ui.screens.dialpad.DialpadKeypad
import com.voxa.sip.ui.screens.dialpad.SuggestedContactRow
import com.voxa.sip.ui.screens.dialpad.T9_MAP
import com.voxa.sip.ui.theme.VoxaElevation
import com.voxa.sip.ui.theme.VoxaRadius
import kotlinx.coroutines.awaitCancellation

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun DialpadScreen(
    vm: SipViewModel,
    onOpenDrawer: () -> Unit,
    onNavigateToAccounts: () -> Unit = {}
) {
    val dialTextFieldValue by vm.dialString.collectAsState()
    val dialString = dialTextFieldValue.text
    val lastDialedNumber by vm.lastDialedNumber.collectAsState()
    val accounts by vm.accounts.collectAsState()
    val contacts by vm.contacts.collectAsState()
    val mostCalled by vm.mostCalledContacts.collectAsState()
    val keypadDesign by vm.keypadDesign.collectAsState()
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val haptic = LocalHapticFeedback.current
    val isWide = configuration.screenWidthDp > 600
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    var showMenu by remember { mutableStateOf(false) }
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current

    val suggestedContacts = remember(dialString, contacts) {
        if (dialString.isBlank()) emptyList()
        else {
            val digitsOnly = dialString.filter { it.isDigit() }
            contacts.asSequence().filter { contact ->
                contact.name.contains(dialString, ignoreCase = true) ||
                contact.numbers.any { it.filter { it.isDigit() }.contains(dialString) } ||
                (digitsOnly.isNotBlank() && contact.name.lowercase().mapNotNull { T9_MAP[it] }.joinToString("").contains(digitsOnly))
            }.take(5).toList()
        }
    }

    // Landscape: two-pane — keypad on the left, suggestions on the right
    if (isLandscape) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .navigationBarsPadding()
        ) {
            // ── LEFT pane: dial display + keypad + call button ──
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                BoxWithConstraints(
                    Modifier
                        .widthIn(max = 430.dp)
                        .fillMaxWidth()
                        .fillMaxHeight()
                ) {
                    val fitW = minOf(430.dp, maxWidth)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        // Dial display row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Box {
                                IconButton(onClick = { showMenu = true }) {
                                    Icon(
                                        imageVector = Icons.Default.MoreVert,
                                        contentDescription = "More",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                    if (clipboardManager.hasText()) {
                                        DropdownMenuItem(
                                            text = { Text("Paste") },
                                            onClick = {
                                                showMenu = false
                                                clipboardManager.getText()?.text?.let { text ->
                                                    text.trim().removePrefix("sip:").removePrefix("sips:")
                                                        .filter { it.isLetterOrDigit() || it in setOf('+', '*', '#', '@', '.', '-', '_') }
                                                        .forEach { vm.dialPad(it) }
                                                }
                                            }
                                        )
                                    }
                                    if (dialString.isNotEmpty()) {
                                        DropdownMenuItem(
                                            text = { Text("Add to contact") },
                                            onClick = {
                                                showMenu = false
                                                try {
                                                    val intent = android.content.Intent(android.content.Intent.ACTION_INSERT).apply {
                                                        type = android.provider.ContactsContract.Contacts.CONTENT_TYPE
                                                        putExtra(android.provider.ContactsContract.Intents.Insert.PHONE, dialString)
                                                    }
                                                    context.startActivity(intent)
                                                } catch (_: Exception) {
                                                    android.widget.Toast.makeText(context, "Contacts app unavailable", android.widget.Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                            InterceptPlatformTextInput(interceptor = { _, _ -> awaitCancellation() }) {
                                BasicTextField(
                                    value = dialTextFieldValue,
                                    onValueChange = {
                                        vm.setDialString(it.copy(text = it.text.filter { c -> c.isDigit() || c == '+' || c == '*' || c == '#' }))
                                    },
                                    visualTransformation = PhoneNumberTransformation(),
                                    textStyle = MaterialTheme.typography.headlineMedium.copy(
                                        fontSize = 36.sp,
                                        fontWeight = FontWeight.Normal,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        textAlign = TextAlign.Center,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                    maxLines = 1,
                                    singleLine = true,
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary)
                                )
                            }
                            AnimatedVisibility(visible = dialString.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .combinedClickable(
                                            onClick = { vm.backspace() },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                vm.clearDial()
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Backspace,
                                        contentDescription = "Backspace",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (dialString.isEmpty()) Spacer(Modifier.size(48.dp))
                        }

                        Spacer(Modifier.height(8.dp))

                        // Keypad grid
                        val keys = listOf(
                            Triple("1", "", null),
                            Triple("2", "ABC", null),
                            Triple("3", "DEF", null),
                            Triple("4", "GHI", null),
                            Triple("5", "JKL", null),
                            Triple("6", "MNO", null),
                            Triple("7", "PQRS", null),
                            Triple("8", "TUV", null),
                            Triple("9", "WXYZ", null),
                            Triple("*", "", null),
                            Triple("0", "+", null),
                            Triple("#", "", null),
                        )

                        val callAction = {
                            val last = lastDialedNumber
                            when {
                                dialString.isNotEmpty() -> vm.makeCall()
                                !last.isNullOrEmpty() -> {
                                    vm.setDialString(androidx.compose.ui.text.input.TextFieldValue(last))
                                    vm.makeCall(last)
                                }
                            }
                        }

                        if (keypadDesign == KeypadDesign.Ring) {
                            DialpadKeypad(
                                keys = keys,
                                design = keypadDesign,
                                onKeyPress = { vm.dialPad(it) },
                                onZeroLongPress = { vm.dialPad('+') },
                                onCallClick = callAction,
                                fitWithinWidth = fitW
                            )
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                DialpadKeypad(
                                    keys = keys,
                                    design = keypadDesign,
                                    onKeyPress = { vm.dialPad(it) },
                                    onZeroLongPress = { vm.dialPad('+') },
                                    onCallClick = null,
                                    fitWithinWidth = fitW - 68.dp
                                )
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(60.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                        .clickableWithRipple(onClick = callAction)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Call,
                                        contentDescription = "Call",
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            VerticalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )

            // ── RIGHT pane: suggestions (Most Called / matches) + ad ──
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                        .clipToBounds()
                ) {
                    if (dialString.isEmpty() && mostCalled.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                        ) {
                            Text(
                                text = "Most Called",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp)
                            )
                            mostCalled.forEach { contact ->
                                key(contact.id) {
                                    SuggestedContactRow(contact) { num ->
                                        vm.prefillDialer(num)
                                        vm.makeCall()
                                    }
                                }
                            }
                        }
                    } else if (suggestedContacts.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                        ) {
                            suggestedContacts.forEach { contact ->
                                key(contact.id) {
                                    SuggestedContactRow(contact) { num ->
                                        vm.prefillDialer(num)
                                        vm.makeCall()
                                    }
                                }
                            }
                        }
                    } else if (dialString.isNotEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                "No matching contacts",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                    } else {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                "Frequently called contacts appear here",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                    }
                }
            }
        }
    } else {
        // Portrait: Non-overlapping Material 3 Expressive vertical split —
        // scrollable suggestions above (weight 1f), expressive rounded dialpad card below.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            // ── Suggestion area: takes all remaining space above the dialpad, zero overlap ──
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .clipToBounds()
            ) {
                if (dialString.isEmpty() && mostCalled.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = "Most called",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 8.dp)
                        )
                        mostCalled.forEach { contact ->
                            key(contact.id) {
                                SuggestedContactRow(contact) { num ->
                                    vm.prefillDialer(num)
                                    vm.makeCall()
                                }
                            }
                        }
                    }
                } else if (suggestedContacts.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    ) {
                        suggestedContacts.forEach { contact ->
                            key(contact.id) {
                                SuggestedContactRow(contact) { num ->
                                    vm.prefillDialer(num)
                                    vm.makeCall()
                                }
                            }
                        }
                    }
                } else if (dialString.isNotEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "No matching contacts",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            }

            // ── Expressive Material 3 Bottom Dialpad Card (clean single navigationBarsPadding) ──
            androidx.compose.material3.Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(
                    topStart = VoxaRadius.sheet,
                    topEnd = VoxaRadius.sheet
                ),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                tonalElevation = 0.dp,
                shadowElevation = VoxaElevation.high,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(top = 10.dp)
                        .navigationBarsPadding(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Dial display row inside a subtle expressive container
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Box {
                            IconButton(onClick = { showMenu = true }) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "More",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                if (clipboardManager.hasText()) {
                                    DropdownMenuItem(
                                        text = { Text("Paste") },
                                        onClick = {
                                            showMenu = false
                                            clipboardManager.getText()?.text?.let { text ->
                                                text.trim().removePrefix("sip:").removePrefix("sips:")
                                                    .filter { it.isLetterOrDigit() || it in setOf('+', '*', '#', '@', '.', '-', '_') }
                                                    .forEach { vm.dialPad(it) }
                                            }
                                        }
                                    )
                                }
                                if (dialString.isNotEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text("Add to contact") },
                                        onClick = {
                                            showMenu = false
                                            try {
                                                val intent = android.content.Intent(android.content.Intent.ACTION_INSERT).apply {
                                                    type = android.provider.ContactsContract.Contacts.CONTENT_TYPE
                                                    putExtra(android.provider.ContactsContract.Intents.Insert.PHONE, dialString)
                                                }
                                                context.startActivity(intent)
                                            } catch (_: Exception) {
                                                android.widget.Toast.makeText(context, "Contacts app unavailable", android.widget.Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    )
                                }
                            }
                        }
                        InterceptPlatformTextInput(interceptor = { _, _ -> awaitCancellation() }) {
                            BasicTextField(
                                value = dialTextFieldValue,
                                onValueChange = {
                                    vm.setDialString(it.copy(text = it.text.filter { c -> c.isDigit() || c == '+' || c == '*' || c == '#' }))
                                },
                                visualTransformation = PhoneNumberTransformation(),
                                textStyle = MaterialTheme.typography.headlineMedium.copy(
                                    fontSize = if (isWide) 34.sp else 28.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                    fontFeatureSettings = "tnum"
                                ),
                                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                maxLines = 1,
                                singleLine = true,
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary)
                            )
                        }
                        AnimatedVisibility(visible = dialString.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .combinedClickable(
                                        onClick = { vm.backspace() },
                                        onLongClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            vm.clearDial()
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Backspace,
                                    contentDescription = "Backspace",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (dialString.isEmpty()) Spacer(Modifier.size(48.dp))
                    }

                    Spacer(Modifier.height(6.dp))

                    val keys = listOf(
                        Triple("1", "", null),
                        Triple("2", "ABC", null),
                        Triple("3", "DEF", null),
                        Triple("4", "GHI", null),
                        Triple("5", "JKL", null),
                        Triple("6", "MNO", null),
                        Triple("7", "PQRS", null),
                        Triple("8", "TUV", null),
                        Triple("9", "WXYZ", null),
                        Triple("*", "", null),
                        Triple("0", "+", null),
                        Triple("#", "", null),
                    )

                    val callAction = {
                        val last = lastDialedNumber
                        when {
                            dialString.isNotEmpty() -> vm.makeCall()
                            !last.isNullOrEmpty() -> {
                                vm.setDialString(androidx.compose.ui.text.input.TextFieldValue(last))
                                vm.makeCall(last)
                            }
                        }
                    }

                    DialpadKeypad(
                        keys = keys,
                        design = keypadDesign,
                        onKeyPress = { vm.dialPad(it) },
                        onZeroLongPress = { vm.dialPad('+') },
                        onCallClick = if (keypadDesign == KeypadDesign.Ring) callAction else null
                    )
                    if (keypadDesign != KeypadDesign.Ring) {
                        Spacer(Modifier.height(12.dp))

                        Surface(
                            onClick = callAction,
                            shape = RoundedCornerShape(VoxaRadius.key),
                            color = MaterialTheme.colorScheme.primary,
                            shadowElevation = VoxaElevation.mid,
                            modifier = Modifier
                                .width(if (isWide) 260.dp else 224.dp)
                                .height(60.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Call,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(21.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = if (dialString.isEmpty() && !lastDialedNumber.isNullOrEmpty()) "Call again" else "Call",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    }

                    // Exact clearance for the 58dp FloatingPillNavBar + 20dp vertical margin
                    Spacer(Modifier.height(86.dp))
                }
            }
        }
    } // end if/else landscape/portrait
}

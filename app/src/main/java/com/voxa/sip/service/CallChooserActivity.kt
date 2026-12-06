package com.voxa.sip.service

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voxa.sip.data.model.ThemeMode
import com.voxa.sip.ui.theme.VoxaTheme

/**
 * Lightweight translucent modal shown when Android's Google Phone dialer invokes
 * VoxaCallRedirectionService in ASK_EVERY_TIME mode.
 */
class CallChooserActivity : ComponentActivity() {

    companion object {
        const val EXTRA_TOKEN = "extra_token"
        const val EXTRA_NUMBER = "extra_number"
        private const val KEY_HANDLED = "state_handled"
    }

    private var handled = false
    private var token by mutableStateOf("")
    private var number by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handled = savedInstanceState?.getBoolean(KEY_HANDLED, false) ?: false
        token = intent.getStringExtra(EXTRA_TOKEN) ?: ""
        number = intent.getStringExtra(EXTRA_NUMBER) ?: ""
        if (token.isBlank() || number.isBlank()) {
            finish()
            return
        }

        setContent {
            VoxaTheme(themeMode = ThemeMode.System) {
                CallChooserOverlay(
                    number = number,
                    onPickVoxa = {
                        if (!handled) {
                            handled = true
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                VoxaCallRedirectionService.completeWithVoxaSip(this, token, number)
                            }
                            finish()
                        }
                    },
                    onPickSim = {
                        if (!handled) {
                            handled = true
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                VoxaCallRedirectionService.completeWithSim(token)
                            }
                            finish()
                        }
                    },
                    onDismiss = {
                        if (!handled) {
                            handled = true
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                VoxaCallRedirectionService.completeWithSim(token)
                            }
                            finish()
                        }
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val newToken = intent.getStringExtra(EXTRA_TOKEN) ?: ""
        val newNumber = intent.getStringExtra(EXTRA_NUMBER) ?: ""
        if (newToken.isNotBlank() && newToken != token) {
            if (!handled && token.isNotBlank() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                VoxaCallRedirectionService.completeWithSim(token)
            }
            handled = false
            token = newToken
            number = newNumber
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_HANDLED, handled)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!isChangingConfigurations && !handled && token.isNotBlank() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            handled = true
            VoxaCallRedirectionService.completeWithSim(token)
        }
    }
}

@Composable
private fun CallChooserOverlay(
    number: String,
    onPickVoxa: () -> Unit,
    onPickSim: () -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = false) {}
                .navigationBarsPadding()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Place Call",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = number,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))

                Surface(
                    onClick = onPickVoxa,
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Call via Voxa SIP",
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "Encrypted VoIP / Internet Calling",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Icon(Icons.Default.Phone, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                }

                Surface(
                    onClick = onPickSim,
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.SimCard,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Call via Mobile SIM",
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "Standard carrier voice network",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

package com.voxa.sip.service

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
    }

    private var handled = false
    private var token: String = ""
    private var number: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        token = intent.getStringExtra(EXTRA_TOKEN) ?: ""
        number = intent.getStringExtra(EXTRA_NUMBER) ?: ""
        if (token.isBlank() || number.isBlank()) {
            finish()
            return
        }

        setContent {
            VoxaTheme(themeMode = ThemeMode.Dark) {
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

    override fun onDestroy() {
        super.onDestroy()
        if (!handled && token.isNotBlank() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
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
            color = Color(0xFF11161D),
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
                    color = Color.White
                )
                Text(
                    text = number,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color(0xFF8B98A9)
                )
                Spacer(Modifier.height(4.dp))

                Surface(
                    onClick = onPickVoxa,
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF10B981).copy(alpha = 0.16f),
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
                                .background(Color(0xFF10B981)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Call via Voxa SIP", fontWeight = FontWeight.SemiBold, color = Color.White)
                            Text("Encrypted VoIP / Internet Calling", style = MaterialTheme.typography.bodySmall, color = Color(0xFF10B981))
                        }
                        Icon(Icons.Default.Phone, contentDescription = null, tint = Color(0xFF10B981))
                    }
                }

                Surface(
                    onClick = onPickSim,
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF1D2632),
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
                                .background(Color(0xFF2B3748)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.SimCard, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Call via Mobile SIM", fontWeight = FontWeight.SemiBold, color = Color.White)
                            Text("Standard carrier voice network", style = MaterialTheme.typography.bodySmall, color = Color(0xFF8B98A9))
                        }
                    }
                }
            }
        }
    }
}

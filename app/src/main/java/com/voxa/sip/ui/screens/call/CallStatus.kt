package com.voxa.sip.ui.screens.call

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voxa.sip.data.model.CallSession
import com.voxa.sip.data.model.CallState
import com.voxa.sip.data.model.EncryptionLevel
import com.voxa.sip.data.model.SipAccount
import com.voxa.sip.ui.theme.VoxaAmber
import com.voxa.sip.ui.theme.VoxaEmerald
import com.voxa.sip.ui.theme.VoxaTeal

@Composable
fun PulsingStateLabel(
    state: CallState,
    showShadow: Boolean = false,
    textColor: Color? = null
) {
    val infiniteTransition = rememberInfiniteTransition(label = "statePulse")

    val alpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.4f,
        animationSpec = infiniteRepeatable(
            animation = tween(800),
            repeatMode = RepeatMode.Reverse
        ),
        label = "alpha"
    )

    val dot1Alpha by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(600, delayMillis = 0),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot1"
    )
    val dot2Alpha by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(600, delayMillis = 200),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot2"
    )
    val dot3Alpha by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(600, delayMillis = 400),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot3"
    )

    val label = when (state) {
        CallState.CALLING -> "Calling"
        CallState.INCOMING -> "Incoming"
        CallState.EARLY -> "Ringing"
        CallState.CONNECTING -> "Connecting"
        else -> ""
    }

    val color = textColor ?: when (state) {
        CallState.INCOMING -> MaterialTheme.colorScheme.primary
        CallState.CONNECTING -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onBackground
    }

    val style = MaterialTheme.typography.titleLarge.copy(
        shadow = if (showShadow) Shadow(Color.Black, Offset(1f, 1f), 4f) else null
    )

    Box(contentAlignment = Alignment.Center) {
        Row(
            modifier = Modifier.width(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.width(24.dp))
            Text(
                text = label,
                style = style,
                color = color.copy(alpha = alpha)
            )
            Box(modifier = Modifier.width(24.dp)) {
                Row {
                    Text(text = ".", style = style, color = color.copy(alpha = dot1Alpha * alpha))
                    Text(text = ".", style = style, color = color.copy(alpha = dot2Alpha * alpha))
                    Text(text = ".", style = style, color = color.copy(alpha = dot3Alpha * alpha))
                }
            }
        }
    }
}

@Composable
fun CallEncryptionBadge(
    session: CallSession,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    photoMode: Boolean = false
) {
    val accentColor = when (session.encryptionLevel) {
        EncryptionLevel.FULL_TLS_SRTP -> VoxaEmerald
        EncryptionLevel.MEDIA_ONLY_SRTP -> VoxaTeal
        EncryptionLevel.SIGNALING_ONLY_TLS -> VoxaAmber
        EncryptionLevel.UNENCRYPTED -> VoxaAmber
    }
    val icon = when (session.encryptionLevel) {
        EncryptionLevel.FULL_TLS_SRTP -> Icons.Default.VerifiedUser
        EncryptionLevel.MEDIA_ONLY_SRTP -> Icons.Default.Lock
        EncryptionLevel.SIGNALING_ONLY_TLS -> Icons.Default.Security
        EncryptionLevel.UNENCRYPTED -> Icons.Default.LockOpen
    }
    val containerColor = if (photoMode) {
        Color.Black.copy(alpha = 0.45f)
    } else {
        accentColor.copy(alpha = 0.14f)
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.55f)),
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = session.encryptionLevel.badgeLabel,
                tint = accentColor,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = session.encryptionLevel.badgeLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (photoMode) Color.White else accentColor
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallEncryptionDetailsSheet(
    session: CallSession,
    account: SipAccount?,
    onDismiss: () -> Unit
) {
    val accentColor = when (session.encryptionLevel) {
        EncryptionLevel.FULL_TLS_SRTP -> VoxaEmerald
        EncryptionLevel.MEDIA_ONLY_SRTP -> VoxaTeal
        EncryptionLevel.SIGNALING_ONLY_TLS -> VoxaAmber
        EncryptionLevel.UNENCRYPTED -> VoxaAmber
    }
    val icon = when (session.encryptionLevel) {
        EncryptionLevel.FULL_TLS_SRTP -> Icons.Default.VerifiedUser
        EncryptionLevel.MEDIA_ONLY_SRTP -> Icons.Default.Lock
        EncryptionLevel.SIGNALING_ONLY_TLS -> Icons.Default.Security
        EncryptionLevel.UNENCRYPTED -> Icons.Default.LockOpen
    }
    val summaryText = when (session.encryptionLevel) {
        EncryptionLevel.FULL_TLS_SRTP -> "Both SIP signaling (TLS 1.2) and voice media (SDES-SRTP) are encrypted."
        EncryptionLevel.MEDIA_ONLY_SRTP -> "Voice audio is encrypted with SRTP, while SIP signaling uses ${session.transportLabel}."
        EncryptionLevel.SIGNALING_ONLY_TLS -> "SIP signaling uses TLS, but voice media is not currently encrypted with SRTP."
        EncryptionLevel.UNENCRYPTED -> "This call uses standard ${session.transportLabel} signaling and unencrypted RTP audio."
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = { BottomSheetDefaults.DragHandle() },
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Call Security — ${session.encryptionLevel.badgeLabel}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

            EncryptionDetailRow(
                label = "SIP Signaling",
                value = if (session.isSignalingEncrypted) "${session.transportLabel} (Encrypted)" else "${session.transportLabel} (Cleartext)",
                highlightColor = if (session.isSignalingEncrypted) VoxaEmerald else VoxaAmber
            )
            EncryptionDetailRow(
                label = "Voice Media",
                value = if (session.isMediaEncrypted) "SRTP Active" else "RTP (Unencrypted)",
                highlightColor = if (session.isMediaEncrypted) VoxaEmerald else VoxaAmber
            )
            EncryptionDetailRow(
                label = "Cipher Suite",
                value = session.encryptionSuite?.ifBlank { null } ?: "Negotiating…"
            )
            EncryptionDetailRow(
                label = "Audio Codec",
                value = session.negotiatedCodec?.ifBlank { null } ?: "Negotiating…"
            )
            if (account != null) {
                EncryptionDetailRow(
                    label = "Account SRTP Policy",
                    value = account.srtpMode.label
                )
                if (account.transport == com.voxa.sip.data.model.Transport.TLS) {
                    EncryptionDetailRow(
                        label = "TLS Server Cert Check",
                        value = if (account.tlsVerifyServer) "Strict (Android System CAs)" else "Relaxed"
                    )
                }
            }
        }
    }
}

@Composable
private fun EncryptionDetailRow(
    label: String,
    value: String,
    highlightColor: Color? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = highlightColor ?: MaterialTheme.colorScheme.onSurface
        )
    }
}

fun formatDuration(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "%02d:%02d:%02d".format(h, m, s)
    else "%02d:%02d".format(m, s)
}

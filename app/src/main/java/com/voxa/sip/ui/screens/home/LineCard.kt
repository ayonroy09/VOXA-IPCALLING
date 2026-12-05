package com.voxa.sip.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.voxa.sip.data.model.RegStatus
import com.voxa.sip.data.model.SipAccount
import com.voxa.sip.data.model.SrtpMode
import com.voxa.sip.ui.theme.VoxaAmber
import com.voxa.sip.ui.theme.VoxaCoral
import com.voxa.sip.ui.theme.VoxaEmerald
import com.voxa.sip.ui.theme.VoxaRadius
import com.voxa.sip.ui.theme.VoxaSpace

private fun lineSummary(account: SipAccount): String = when {
    account.regStatus == RegStatus.REGISTERED &&
        account.srtpMode == SrtpMode.MANDATORY -> "Connected · every call is encrypted"
    account.regStatus == RegStatus.REGISTERED &&
        account.srtpMode == SrtpMode.OPTIONAL -> "Connected · calls are encrypted when possible"
    account.regStatus == RegStatus.REGISTERED -> "Connected · ready to call"
    account.regStatus == RegStatus.REGISTERING -> "Connecting to your provider…"
    account.regStatus == RegStatus.ERROR -> "Can't reach the provider. Check the account details."
    else -> "Not connected yet. Open the account to sign in again."
}

/**
 * The one focal point of Home: which line you are on, whether it is ready, and
 * a single obvious call action. Wording stays plain — no SIP jargon, no fake
 * "encrypted" claim: the encryption note only appears when SRTP is on.
 */
@Composable
fun LineCard(
    accounts: List<SipAccount>,
    onMakeCall: () -> Unit,
    onFixAccount: () -> Unit
) {
    val account = accounts.firstOrNull { it.isEnabled && it.isDefault }
        ?: accounts.firstOrNull { it.isEnabled }
        ?: accounts.firstOrNull { it.isDefault }
        ?: accounts.firstOrNull()
    val registered = account?.regStatus == RegStatus.REGISTERED
    val statusColor = when (account?.regStatus) {
        RegStatus.REGISTERED -> VoxaEmerald
        RegStatus.REGISTERING -> VoxaAmber
        RegStatus.ERROR -> VoxaCoral
        else -> VoxaAmber
    }
    val statusBadge = when (account?.regStatus) {
        RegStatus.REGISTERED -> "Ready"
        RegStatus.REGISTERING -> "Connecting"
        RegStatus.ERROR -> "Attention"
        else -> if (account == null) "Setup" else "Offline"
    }
    val ctaContainer = if (registered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer
    val ctaContent = if (registered) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(VoxaRadius.card),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = VoxaSpace.lg, vertical = VoxaSpace.sm)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                shape = RoundedCornerShape(VoxaRadius.card)
            )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(VoxaSpace.sm)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(
                                color = statusColor,
                                shape = CircleShape
                            )
                    )
                    Text(
                        text = if (account == null) "No line yet" else "Your line",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    color = statusColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(VoxaRadius.pill)
                ) {
                    Text(
                        text = statusBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(Modifier.height(VoxaSpace.sm))

            Text(
                text = account?.displayName?.ifBlank { "${account.username}@${account.domain}" } ?: "Set up a SIP account",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (account != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${account.username}@${account.domain} · ${account.transport.name}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(VoxaSpace.xs))

            Text(
                text = account?.let(::lineSummary)
                    ?: "Add your provider once and Voxa keeps the line ready in the background.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(18.dp))

            Surface(
                onClick = if (registered) onMakeCall else onFixAccount,
                shape = RoundedCornerShape(VoxaRadius.key),
                color = ctaContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = when {
                            account == null -> Icons.Default.Add
                            registered -> Icons.Default.Call
                            else -> Icons.Default.Refresh
                        },
                        contentDescription = null,
                        tint = ctaContent,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(VoxaSpace.sm))
                    Text(
                        text = when {
                            account == null -> "Add an account"
                            registered -> "Call someone"
                            else -> "Fix the connection"
                        },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = ctaContent
                    )
                }
            }
        }
    }
}

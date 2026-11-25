package com.voxa.sip.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voxa.sip.data.model.RegStatus
import com.voxa.sip.data.model.SipAccount
import com.voxa.sip.ui.SipViewModel
import kotlinx.coroutines.delay

/**
 * Small unobtrusive pill shown while Google Phone owns an active call, so the user who
 * opens Voxa during a system-dialer call sees why Voxa's own call controls are hidden.
 */
@Composable
fun ActiveInPhoneAppPill(visible: Boolean, modifier: Modifier = Modifier) {
    if (!visible) return
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f),
            shadowElevation = 3.dp,
            modifier = Modifier.padding(top = 12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(DotGreen)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Active call in your Phone app",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

val DotGreen = Color(0xFF4CAF50)
val DotRed = Color(0xFFF44336)
val DotAmber = Color(0xFFFF9800)
val DotGrey = Color(0xFF9E9E9E)

val ColorPro = Color(0xFFBC4749) // User requested deep red for Pro accent

@Composable
fun TopBarBalanceChip(
    account: SipAccount?,
    vm: SipViewModel?,
    modifier: Modifier = Modifier
) {
    if (account == null || vm == null) return
    if (!com.voxa.sip.data.repository.BalanceRepository.isBalanceSupported(account)) return

    val context = LocalContext.current
    val balanceMap by vm.balances.collectAsState()
    val loadingSet by vm.balanceLoading.collectAsState()
    val isLoading = account.id in loadingSet
    val balance = balanceMap[account.id] ?: balanceMap[account.username.trim()]
    val currency = com.voxa.sip.data.repository.BalanceRepository.resolveCurrencySymbol(account)

    LaunchedEffect(account.id, account.username, account.domain, account.balanceApiUrl) {
        vm.fetchBalance(account, context, force = false)
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
        modifier = modifier.clickable {
            vm.fetchBalance(account, context, force = true)
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = currency,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(4.dp))
            val cleanBalance = (balance ?: if (isLoading) "…" else "—")
                .replace("BDT", "")
                .replace("৳", "")
                .replace(currency, "")
                .trim()
            Text(
                text = cleanBalance,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                ),
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1
            )
        }
    }
}

@Composable
fun TopBarAccountIndicator(
    accounts: List<SipAccount>,
    vm: SipViewModel? = null,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val vmActiveAccount by (vm?.activeAccount?.collectAsState() ?: remember { mutableStateOf(null) })
    val activeAccount = vmActiveAccount ?: accounts.firstOrNull { it.isEnabled } ?: accounts.firstOrNull()

    val regDotColor = when {
        activeAccount != null -> when (activeAccount.regStatus) {
            RegStatus.REGISTERED  -> DotGreen
            RegStatus.REGISTERING -> DotAmber
            RegStatus.ERROR       -> DotRed
            else                  -> DotGrey
        }
        accounts.any { it.regStatus == RegStatus.REGISTERED }    -> DotGreen
        accounts.any { it.regStatus == RegStatus.REGISTERING }   -> DotAmber
        accounts.any { it.regStatus == RegStatus.ERROR }         -> DotRed
        else                                                      -> DotGrey
    }

    if (activeAccount == null) return

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.then(if (onClick != null) Modifier.clickable { onClick.invoke() } else Modifier)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            Text(
                text = activeAccount.displayName.ifBlank { activeAccount.username },
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 96.dp)
            )

            Spacer(Modifier.width(6.dp))

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(regDotColor.copy(alpha = 0.25f))
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(regDotColor)
                )
            }
        }
    }
}

@Composable
fun EmptyState(message: String, icon: ImageVector = Icons.Default.Info) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun RegStatusIndicator(
    accounts: List<SipAccount>,
    vm: SipViewModel? = null,
    showAccountInfo: SipAccount? = null
) {
    val vmActiveAccount by (vm?.activeAccount?.collectAsState() ?: remember { mutableStateOf(null) })
    val activeAccount = showAccountInfo ?: vmActiveAccount ?: accounts.firstOrNull { it.isEnabled } ?: accounts.firstOrNull()

    val regDotColor = when {
        activeAccount != null -> when (activeAccount.regStatus) {
            RegStatus.REGISTERED  -> DotGreen
            RegStatus.REGISTERING -> DotAmber
            RegStatus.ERROR       -> DotRed
            else                  -> DotGrey
        }
        accounts.any { it.regStatus == RegStatus.REGISTERED }    -> DotGreen
        accounts.any { it.regStatus == RegStatus.REGISTERING }   -> DotAmber
        accounts.any { it.regStatus == RegStatus.ERROR }         -> DotRed
        else                                                      -> DotGrey
    }
    val context = LocalContext.current

    Column(
        modifier = Modifier.padding(start = 12.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(regDotColor.copy(alpha = 0.2f))
                )
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(regDotColor)
                )
            }
            if (activeAccount != null) {
                Spacer(Modifier.width(6.dp)) // Increased from 4
                Text(
                    text = activeAccount.displayName,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp), // Increased from 9.sp
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 140.dp) // Increased from 120
                )
            }
        }

        if (activeAccount != null && vm != null && com.voxa.sip.data.repository.BalanceRepository.isBalanceSupported(activeAccount)) {
            val balanceMap by vm.balances.collectAsState()
            val balance = balanceMap[activeAccount.id]
            val currency = com.voxa.sip.data.repository.BalanceRepository.resolveCurrencySymbol(activeAccount)

            LaunchedEffect(activeAccount.id, activeAccount.domain, activeAccount.balanceApiUrl) {
                vm.fetchBalance(activeAccount, context)
            }

            Row(
                modifier = Modifier
                    .padding(top = 1.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                    .clickable {
                        vm.fetchBalance(activeAccount, context)
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .widthIn(min = 60.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                val cleanBalance = (balance ?: "…").replace("BDT", "").replace("৳", "").replace(currency, "").trim()
                Text(
                    text = cleanBalance,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    text = currency,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

package com.voxa.sip.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.voxa.sip.NavDest
import com.voxa.sip.data.model.CallSession
import com.voxa.sip.data.model.CallState
import com.voxa.sip.ui.theme.GlassMode
import com.voxa.sip.ui.theme.LocalGlassMode
import com.voxa.sip.ui.theme.VoxaMotion
import com.voxa.sip.ui.theme.VoxaRadius
import com.voxa.sip.ui.theme.VoxaSignal
import com.voxa.sip.ui.theme.VoxaSpace
import kotlinx.coroutines.launch
import kotlin.math.abs

data class PillNavItem(
    val title: String,
    val icon: ImageVector,
    val route: String
)

/**
 * The 4.4 navigation dock: three labelled tabs in one full-width surface plus a
 * detached menu key. The active tab is a jade capsule that slides with the
 * pager, so the destination is always readable as text and not only as an icon.
 */
@Composable
fun FloatingPillNavBar(
    navController: NavController,
    pagerState: PagerState,
    currentRoute: String,
    callSession: CallSession?,
    showFullIncomingScreen: Boolean,
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()
    val hasActiveCall = callSession != null && callSession.state != CallState.DISCONNECTED
    val isMainScreen = currentRoute == NavDest.Home.route ||
            currentRoute == NavDest.Keypad.route ||
            currentRoute == NavDest.Contacts.route

    if (hasActiveCall || !isMainScreen) return

    val items = remember {
        listOf(
            PillNavItem("Recents", Icons.Default.Home, NavDest.Home.route),
            PillNavItem("Keypad", Icons.Default.Dialpad, NavDest.Keypad.route),
            PillNavItem("Contacts", Icons.Default.Contacts, NavDest.Contacts.route)
        )
    }

    val glassMode = LocalGlassMode.current
    val isGlass = glassMode != GlassMode.None
    val isQuartz = glassMode == GlassMode.Quartz

    val dockShape = RoundedCornerShape(VoxaRadius.key)
    val dockHeight = 64.dp
    val dockBg = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.98f)
    val dockBorder = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)

    val glassBackground = when {
        isQuartz -> Brush.verticalGradient(listOf(Color(0xF2FCFAF5), Color(0xDDEDE8DE)))
        isGlass -> Brush.verticalGradient(listOf(Color(0xE61C1A16), Color(0xCC14130F)))
        else -> null
    }
    val glassBorder = when {
        isQuartz -> Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.95f), Color.Black.copy(alpha = 0.12f)))
        isGlass -> Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.08f)))
        else -> null
    }

    val activeIndicatorBg = when {
        isQuartz -> MaterialTheme.colorScheme.primaryContainer
        isGlass -> VoxaSignal.jadeDark.copy(alpha = 0.20f)
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val activeContentColor = when {
        isQuartz -> MaterialTheme.colorScheme.onPrimaryContainer
        isGlass -> VoxaSignal.jadeDark
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    val inactiveContentColor = when {
        isQuartz -> Color.Black.copy(alpha = 0.55f)
        isGlass -> Color.White.copy(alpha = 0.62f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val scrollPosition = (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 2f)
    val indicatorOffset by animateFloatAsState(
        targetValue = scrollPosition,
        animationSpec = tween(durationMillis = VoxaMotion.base),
        label = "navIndicator"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = VoxaSpace.lg, vertical = VoxaSpace.sm),
        horizontalArrangement = Arrangement.spacedBy(VoxaSpace.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier
                .weight(1f)
                .height(dockHeight)
                .shadow(
                    elevation = if (isGlass) 12.dp else 6.dp,
                    shape = dockShape,
                    ambientColor = Color.Black.copy(alpha = 0.10f),
                    spotColor = Color.Black.copy(alpha = 0.14f)
                )
                .then(
                    if (isGlass) {
                        Modifier
                            .clip(dockShape)
                            .background(glassBackground!!)
                            .border(1.dp, glassBorder!!, dockShape)
                    } else {
                        Modifier
                            .clip(dockShape)
                            .background(dockBg)
                            .border(1.dp, dockBorder, dockShape)
                    }
                ),
            shape = dockShape,
            color = Color.Transparent,
            tonalElevation = 0.dp
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(5.dp)
            ) {
                val tabWidth = maxWidth / 3f
                val capsule = RoundedCornerShape(21.dp)

                Box(
                    modifier = Modifier
                        .offset(x = tabWidth * indicatorOffset + 2.dp)
                        .width(tabWidth - 4.dp)
                        .fillMaxHeight()
                        .clip(capsule)
                        .background(activeIndicatorBg)
                )

                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items.forEachIndexed { index, item ->
                        val distance = abs(scrollPosition - index.toFloat()).coerceIn(0f, 1f)
                        val progress = 1f - distance
                        val contentColor = lerp(inactiveContentColor, activeContentColor, progress)
                        val iconSize = (19f + 2f * progress).dp
                        val labelAlpha = 0.62f + 0.38f * progress

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(capsule)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = ripple(bounded = true, radius = 26.dp)
                                ) {
                                    if (pagerState.currentPage != index) {
                                        coroutineScope.launch { pagerState.animateScrollToPage(index) }
                                    }
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = null,
                                tint = contentColor,
                                modifier = Modifier.size(iconSize)
                            )
                            Text(
                                text = item.title,
                                color = contentColor,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (index == pagerState.currentPage) FontWeight.Bold else FontWeight.Medium,
                                    letterSpacing = 0.2.sp
                                ),
                                maxLines = 1,
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .alpha(labelAlpha)
                            )
                        }
                    }
                }
            }
        }

        Surface(
            onClick = onOpenMenu,
            modifier = Modifier
                .size(dockHeight, dockHeight)
                .shadow(
                    elevation = if (isGlass) 18.dp else 10.dp,
                    shape = CircleShape,
                    ambientColor = Color.Black.copy(alpha = 0.14f),
                    spotColor = Color.Black.copy(alpha = 0.18f)
                )
                .then(
                    if (isGlass) {
                        Modifier
                            .clip(CircleShape)
                            .background(glassBackground!!)
                            .border(1.dp, glassBorder!!, CircleShape)
                    } else {
                        Modifier
                            .clip(CircleShape)
                            .background(dockBg)
                            .border(1.dp, dockBorder, CircleShape)
                    }
                ),
            shape = CircleShape,
            color = Color.Transparent,
            tonalElevation = 0.dp
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Icon(
                    imageVector = Icons.Default.MoreHoriz,
                    contentDescription = "More options",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

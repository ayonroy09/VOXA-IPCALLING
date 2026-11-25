package com.voxa.sip.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import com.voxa.sip.NavDest
import com.voxa.sip.data.model.CallSession
import com.voxa.sip.data.model.CallState
import com.voxa.sip.ui.theme.GlassMode
import com.voxa.sip.ui.theme.LocalGlassMode
import kotlinx.coroutines.launch
import kotlin.math.abs

data class PillNavItem(
    val title: String,
    val icon: ImageVector,
    val route: String
)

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

    val containerShape = RoundedCornerShape(30.dp)
    val containerBgColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    val glassBackground = when {
        isQuartz -> Brush.verticalGradient(listOf(Color(0xEBFFFFFF), Color(0xD4F1F5F9)))
        isGlass -> Brush.verticalGradient(listOf(Color(0xE01F2937), Color(0xCC111827)))
        else -> null
    }
    val glassBorder = when {
        isQuartz -> Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.95f), Color.Black.copy(alpha = 0.12f)))
        isGlass -> Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.10f)))
        else -> null
    }

    val activeIndicatorBg = when {
        isQuartz -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        isGlass -> Color.White.copy(alpha = 0.22f)
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val activeContentColor = when {
        isQuartz -> MaterialTheme.colorScheme.primary
        isGlass -> Color.White
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    val inactiveContentColor = when {
        isQuartz -> Color.Black.copy(alpha = 0.55f)
        isGlass -> Color.White.copy(alpha = 0.62f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val scrollPosition = (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 2f)

    // Centered Row prevents hardcoded-offset clipping/overlap on narrow or split screens
    Row(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 1. Material 3 Expressive Floating Navigation Dock Pill
        Surface(
            modifier = Modifier
                .width(204.dp)
                .height(58.dp)
                .shadow(
                    elevation = if (isGlass) 14.dp else 10.dp,
                    shape = containerShape,
                    ambientColor = Color.Black.copy(alpha = 0.18f),
                    spotColor = Color.Black.copy(alpha = 0.22f)
                )
                .then(
                    if (isGlass) {
                        Modifier
                            .clip(containerShape)
                            .background(glassBackground!!)
                            .border(1.dp, glassBorder!!, containerShape)
                    } else {
                        Modifier
                            .clip(containerShape)
                            .background(containerBgColor)
                            .border(1.dp, borderColor, containerShape)
                    }
                ),
            shape = containerShape,
            color = Color.Transparent,
            tonalElevation = 0.dp
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(5.dp)
            ) {
                val tabWidth = maxWidth / 3f

                // Sliding Expressive Capsule Indicator
                Box(
                    modifier = Modifier
                        .offset(x = tabWidth * scrollPosition)
                        .width(tabWidth)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(24.dp))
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
                        val iconSize = (21f + 3f * progress).dp

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(24.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = ripple(bounded = true, radius = 28.dp)
                                ) {
                                    coroutineScope.launch {
                                        pagerState.animateScrollToPage(index)
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = item.title,
                                tint = contentColor,
                                modifier = Modifier.size(iconSize)
                            )
                        }
                    }
                }
            }
        }

        // 2. Expressive Detached Circular Menu Button
        Surface(
            onClick = onOpenMenu,
            modifier = Modifier
                .size(58.dp)
                .shadow(
                    elevation = if (isGlass) 14.dp else 10.dp,
                    shape = CircleShape,
                    ambientColor = Color.Black.copy(alpha = 0.18f),
                    spotColor = Color.Black.copy(alpha = 0.22f)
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
                            .background(containerBgColor)
                            .border(1.dp, borderColor, CircleShape)
                    }
                ),
            shape = CircleShape,
            color = Color.Transparent,
            tonalElevation = 0.dp
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Icon(
                    imageVector = Icons.Default.Menu,
                    contentDescription = "Menu",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(23.dp)
                )
            }
        }
    }
}

package com.voxa.sip.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Voxa "Soft Dial" design tokens — the one place geometry, motion and the accent
 * palette are defined. Screens read colours through [androidx.compose.material3.MaterialTheme]
 * (fed from [VoxaSignal]) and every size through the objects below, so no screen
 * invents its own spacing, radius or accent hue.
 *
 * Soft Dial is deliberately quieter than a dashboard: warm paper instead of
 * screen-white, one forest accent for anything live or actionable, and a
 * generous 26 dp radius that reads as a physical key rather than a chip.
 */

object VoxaSpace {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

object VoxaRadius {
    val field = 14.dp    // inputs, chips, small rows
    val key = 26.dp      // soft keys: dialpad tiles, call action, cards
    val card = 26.dp     // grouped surfaces share the soft-key radius
    val sheet = 32.dp    // sheets and dialogs
    val pill = 100.dp    // fully rounded controls
}

object VoxaElevation {
    val low = 1.dp
    val mid = 3.dp
    val high = 8.dp
}

object VoxaMotion {
    const val fast = 120   // press / hover feedback
    const val base = 200   // state change, indicator slide
    const val slow = 320   // layout and screen transitions
}

/**
 * Soft Dial palette: warm paper and ink neutrals, one forest accent for
 * anything live or actionable, clay amber for hold, brick coral for end.
 * Contrast is checked against the surface each colour is used on
 * (body text >= 4.5:1, controls >= 3:1).
 */
object VoxaSignal {
    // Accent — connection, primary action (5.5:1 on paper)
    val jade = Color(0xFF2F6B4F)
    val jadeContainer = Color(0xFFDCE8DD)
    val onJadeContainer = Color(0xFF1B3D2C)
    val jadeDark = Color(0xFF7FC9A3)
    val jadeContainerDark = Color(0xFF1E3A2C)
    val onJadeContainerDark = Color(0xFFC9E6D3)

    // Status: fully encrypted / connected. One hue cannot reach 4.5:1 on both
    // the warm paper and the night surfaces, so each status has a light and a
    // dark value; VoxaTheme resolves them per surface.
    val emerald = Color(0xFF26664B)      // 6.0:1 on paper
    val emeraldDark = Color(0xFF7FD1A6)  // 9.6:1 on night
    // Status: media-only encryption (voice encrypted, signalling clear).
    val teal = Color(0xFF1F5F66)         // 6.4:1 on paper
    val tealDark = Color(0xFF8FD6D2)     // 10.5:1 on night

    // Holds and unencrypted warnings
    val amber = Color(0xFF8A5A12)
    val amberDark = Color(0xFFF0C173)

    // End call, failures
    val coral = Color(0xFFB3302C)
    val coralDark = Color(0xFFFF9A91)

    // Light neutrals — warm paper, not blue-grey
    val paper = Color(0xFFF4F1EA)
    val paperSurface = Color(0xFFFCFAF5)
    val paperLow = Color(0xFFF9F6EF)
    val paperMid = Color(0xFFEDE8DE)
    val paperHigh = Color(0xFFE4DFD3)
    val paperHighest = Color(0xFFD8D2C4)
    val hairline = Color(0xFFD4CEC0)
    val ink = Color(0xFF2B2A26)
    val inkMuted = Color(0xFF5E5B51)

    // Dark neutrals — warm night, never pure black
    val night = Color(0xFF14130F)
    val nightSurface = Color(0xFF1C1A16)
    val nightLow = Color(0xFF171612)
    val nightMid = Color(0xFF24221C)
    val nightHigh = Color(0xFF2C2922)
    val nightHighest = Color(0xFF37332A)
    val nightHairline = Color(0xFF423D32)
    val chalk = Color(0xFFF1EDE3)
    val chalkMuted = Color(0xFFA9A395)
}

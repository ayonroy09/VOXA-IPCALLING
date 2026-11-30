package com.voxa.sip.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Voxa "Signal" design tokens — the one place geometry, motion and the accent
 * palette are defined. Screens read colours through [androidx.compose.material3.MaterialTheme]
 * (fed from [VoxaSignal]) and every size through the objects below, so no screen
 * invents its own spacing, radius or accent hue.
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
    val key = 24.dp      // dialpad / icon tiles
    val field = 16.dp    // inputs, chips
    val card = 28.dp     // list cards, grouped surfaces
    val sheet = 32.dp    // sheets and dialogs
    val pill = 100.dp    // fully rounded controls
}

object VoxaElevation {
    val low = 1.dp
    val mid = 4.dp
    val high = 10.dp
}

object VoxaMotion {
    const val fast = 120   // press / hover feedback
    const val base = 200   // state change, indicator slide
    const val slow = 320   // layout and screen transitions
}

/**
 * Signal palette: warm ink neutrals, one jade accent for anything live or
 * actionable, amber for hold, coral for end. Contrast is checked against the
 * surface each colour is used on (body text >= 4.5:1, controls >= 3:1).
 */
object VoxaSignal {
    // Accent — connection, primary action
    val jade = Color(0xFF0B7A5B)
    val jadeContainer = Color(0xFFCDEFE1)
    val onJadeContainer = Color(0xFF04301F)
    val jadeDark = Color(0xFF5FE3B0)
    val jadeContainerDark = Color(0xFF0C3A2A)
    val onJadeContainerDark = Color(0xFFBBF7DE)

    // Status: fully encrypted / connected. One hue cannot reach 4.5:1 on both
    // the warm paper and the night surfaces, so each status has a light and a
    // dark value; VoxaTheme resolves them per surface.
    val emerald = Color(0xFF0A7F5D)      // 4.6:1 on paper, 5.0:1 on white
    val emeraldDark = Color(0xFF34C99A)  // 9.3:1 on night
    // Status: media-only encryption (voice encrypted, signalling clear).
    val teal = Color(0xFF0F766E)         // 5.0:1 on paper
    val tealDark = Color(0xFF5EEAD4)     // 13.3:1 on night

    // Holds and unencrypted warnings
    val amber = Color(0xFF9A5B00)
    val amberDark = Color(0xFFF2BE6B)

    // End call, failures
    val coral = Color(0xFFC62F2F)
    val coralDark = Color(0xFFFF9089)

    // Light neutrals — warm paper, not blue-grey
    val paper = Color(0xFFF4F6F1)
    val paperSurface = Color(0xFFFFFFFF)
    val paperLow = Color(0xFFFAFBF8)
    val paperMid = Color(0xFFEFF2EB)
    val paperHigh = Color(0xFFE6EAE0)
    val paperHighest = Color(0xFFDCE1D5)
    val hairline = Color(0xFFC9D0C6)
    val ink = Color(0xFF0E1512)
    val inkMuted = Color(0xFF4E5A53)

    // Dark neutrals — deep green-black
    val night = Color(0xFF080C0A)
    val nightSurface = Color(0xFF101715)
    val nightLow = Color(0xFF0C1211)
    val nightMid = Color(0xFF151D1A)
    val nightHigh = Color(0xFF1B2521)
    val nightHighest = Color(0xFF243029)
    val nightHairline = Color(0xFF2C3A33)
    val chalk = Color(0xFFEDF3EF)
    val chalkMuted = Color(0xFF9EACA4)
}

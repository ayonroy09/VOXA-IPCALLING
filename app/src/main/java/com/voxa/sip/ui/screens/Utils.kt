package com.voxa.sip.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ripple
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

fun cleanUri(uri: String): String {
    val trimmed = uri.trim()
    val inBrackets = if (trimmed.contains("<") && trimmed.contains(">")) {
        trimmed.substringAfter("<").substringBefore(">")
    } else {
        trimmed
    }
    var s = inBrackets.trim()
    when {
        s.startsWith("sip:", ignoreCase = true) -> s = s.substring(4)
        s.startsWith("sips:", ignoreCase = true) -> s = s.substring(5)
        s.startsWith("tel:", ignoreCase = true) -> s = s.substring(4)
        s.startsWith("voxa:", ignoreCase = true) -> s = s.substring(5)
    }
    return s.substringBefore("@").substringBefore(";").trim()
}

fun cleanDisplayName(name: String, uri: String): String {
    val cleanedName = name.replace("\"", "").trim()
    if (cleanedName.isEmpty() ||
        cleanedName.startsWith("sip:", ignoreCase = true) ||
        cleanedName.startsWith("sips:", ignoreCase = true) ||
        cleanedName.startsWith("<sip:", ignoreCase = true) ||
        cleanedName.startsWith("<sips:", ignoreCase = true)
    ) {
        return cleanUri(uri)
    }
    // If it's "Name" <sip:123@domain>, extract Name
    if (cleanedName.contains("<sip:", ignoreCase = true) || cleanedName.contains("<sips:", ignoreCase = true)) {
        return cleanedName.substringBefore("<").trim().ifBlank { cleanUri(uri) }
    }
    return cleanedName
}

fun Modifier.clickableWithRipple(
    enabled: Boolean = true,
    onClick: () -> Unit
): Modifier = composed {
    this.clickable(
        enabled = enabled,
        interactionSource = remember { MutableInteractionSource() },
        indication = ripple(),
        onClick = onClick
    )
}

fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = composed {
    this.clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClick = onClick
    )
}

fun Char.uppercaseCharCompat(): String = this.uppercaseChar().toString()

/**
 * Format phone number for display.
 * BD style: "01728867896" → "01728-867896"
 * International: "+8801728867896" → "+88017-28867896"
 * Raw digits are preserved for actual calls.
 */
fun formatDisplayNumber(raw: String): String {
    if (raw.isEmpty()) return ""
    if (raw.any { it.isLetter() || it == '@' }) return raw
    // Allow digits, +, *, and #
    val digits = raw.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
    if (digits.isEmpty()) return ""

    // Don't apply hyphen formatting if it contains * or # (likely a special code)
    if (digits.contains("*") || digits.contains("#")) return digits

    if (digits.startsWith("+")) {
        val num = digits.removePrefix("+")
        if (num.isEmpty()) return "+"
        if (num.length <= 5) return "+$num"
        return "+${num.substring(0, 5)}-${num.substring(5)}"
    }
    if (digits.length <= 5) return digits
    return "${digits.substring(0, 5)}-${digits.substring(5)}"
}

class PhoneNumberTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val formatted = formatDisplayNumber(raw)
        val offsetMapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int {
                var formattedIdx = 0
                var rawIdx = 0
                while (rawIdx < offset && formattedIdx < formatted.length) {
                    if (formatted[formattedIdx] != '-') rawIdx++
                    formattedIdx++
                }
                return formattedIdx
            }

            override fun transformedToOriginal(offset: Int): Int {
                var rawIdx = 0
                for (i in 0 until offset.coerceAtMost(formatted.length)) {
                    if (formatted[i] != '-') rawIdx++
                }
                return rawIdx.coerceAtMost(raw.length)
            }
        }
        return TransformedText(AnnotatedString(formatted), offsetMapping)
    }
}

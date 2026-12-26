package com.example.hoverlet.ai.provider

/** Normalizes a pasted bearer credential without retaining a scheme in the secret value. */
object ApiCredential {
    private val maskedKey = Regex("•+")

    fun normalize(value: String): String {
        var normalized = value.trim()
        while (normalized.startsWith("Bearer ", ignoreCase = true)) {
            normalized = normalized.substringAfter(' ').trimStart()
        }
        return normalized
    }

    fun isMasked(value: String): Boolean = maskedKey.matches(value.trim())

    fun maskForDisplay(length: Int): String = "•".repeat(length.coerceAtLeast(0))
}

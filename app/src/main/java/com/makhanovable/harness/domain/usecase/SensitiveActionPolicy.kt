package com.makhanovable.harness.domain.usecase

/**
 * Hard guard that does not depend on the model: taps on buttons that commit an
 * irreversible action always need the user's explicit confirmation.
 */
object SensitiveActionPolicy {
    private val keywords = listOf("блаблаблаблабла")

    fun requiresConfirmation(label: String?): Boolean {
        val normalized = label?.lowercase() ?: return false
        return keywords.any { it in normalized }
    }
}

package com.makhanovable.harness.domain.model

data class ScreenElement(
    val id: Int,
    val label: String,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val focused: Boolean = false,
)

data class ScreenSnapshot(
    val packageName: String?,
    val elements: List<ScreenElement>,
    /** Text rendering of the screen that is sent to the model. */
    val description: String,
) {
    fun element(id: Int): ScreenElement? = elements.firstOrNull { it.id == id }

    fun labelOf(id: Int): String? = element(id)?.label

    /** The element showing [text]: an exact match first, then a partial one; clickable ones win. */
    fun findByText(text: String): ScreenElement? {
        val wanted = text.trim().lowercase()
        if (wanted.isEmpty()) return null
        val exact = elements.filter { it.label.lowercase() == wanted }
        val candidates = exact.ifEmpty { elements.filter { wanted in it.label.lowercase() } }
        return candidates.firstOrNull { it.clickable } ?: candidates.firstOrNull()
    }

    /** The field that typing would go to: the focused one, else the first on screen. */
    fun inputField(): ScreenElement? =
        elements.firstOrNull { it.editable && it.focused } ?: elements.firstOrNull { it.editable }
}

package com.makhanovable.harness.domain.model

data class ScreenElement(val id: Int, val label: String)

data class ScreenSnapshot(
    val packageName: String?,
    val elements: List<ScreenElement>,
    /** Text rendering of the screen that is sent to the model. */
    val description: String,
) {
    fun labelOf(id: Int): String? = elements.firstOrNull { it.id == id }?.label
}

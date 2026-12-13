package app.showhow

import kotlinx.serialization.Serializable

/** Plain integer rectangle (no android.graphics.Rect) so all engine and sanitizer code is JVM-testable. */
@Serializable
data class Rect4(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val isEmpty: Boolean get() = right <= left || bottom <= top

    fun contains(other: Rect4): Boolean =
        !isEmpty && !other.isEmpty &&
            other.left >= left && other.top >= top &&
            other.right <= right && other.bottom <= bottom
}

@Serializable
data class UiElement(
    val id: Int,
    val parentId: Int?,
    val className: String,
    val viewId: String?,
    val text: String?,
    val desc: String?,
    val clickable: Boolean,
    val scrollable: Boolean,
    val password: Boolean,
    val visible: Boolean,
    val bounds: Rect4,
    val canScrollForward: Boolean = false,
    val canScrollBackward: Boolean = false,
    val checked: Boolean? = null,
    val rangePercent: Int? = null,
)

/**
 * In-memory, immutable copy of a settled Android accessibility tree.
 * Never persisted to disk; password nodes have text and desc nulled at copy time.
 */
@Serializable
data class ScreenSnapshot(
    val packageName: String,
    val elements: List<UiElement>,
    val takenAtMs: Long,
    val truncated: Boolean = false,
) {
    fun elementById(id: Int): UiElement? = elements.getOrNull(id)?.takeIf { it.id == id }
        ?: elements.firstOrNull { it.id == id }
}

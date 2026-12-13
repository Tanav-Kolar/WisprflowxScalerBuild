package app.showhow

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Copies the active accessibility window into an immutable [ScreenSnapshot] and
 * recycles every [AccessibilityNodeInfo] immediately. No node references escape.
 */
object SnapshotCapture {
    const val MAX_DEPTH = 50
    const val MAX_ELEMENTS = 600

    fun capture(root: AccessibilityNodeInfo?, nowMs: Long = System.currentTimeMillis()): ScreenSnapshot? {
        if (root == null) return null
        val pkg = root.packageName?.toString().orEmpty()
        val elements = ArrayList<UiElement>(64)
        var truncated = false
        val rect = Rect()

        fun walk(node: AccessibilityNodeInfo, parentId: Int?, depth: Int) {
            if (depth >= MAX_DEPTH || elements.size >= MAX_ELEMENTS) {
                truncated = true
                return
            }
            val id = elements.size
            node.getBoundsInScreen(rect)
            val isPassword = node.isPassword
            // Password text and contentDescription never enter a snapshot.
            val text = if (isPassword) null else node.text?.toString()
            val desc = if (isPassword) null else node.contentDescription?.toString()
            val scrollable = node.isScrollable
            val actions = if (scrollable) node.actionList else emptyList()
            val canForward = scrollable && actions.any {
                it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id
            }
            val canBackward = scrollable && actions.any {
                it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id
            }
            val rangePercent = node.rangeInfo?.let { r ->
                val span = r.max - r.min
                if (span > 0f) (((r.current - r.min) / span) * 100f).toInt().coerceIn(0, 100) else null
            }
            elements.add(
                UiElement(
                    id = id,
                    parentId = parentId,
                    className = node.className?.toString().orEmpty(),
                    viewId = node.viewIdResourceName,
                    text = text,
                    desc = desc,
                    clickable = node.isClickable,
                    scrollable = scrollable,
                    password = isPassword,
                    visible = node.isVisibleToUser,
                    bounds = Rect4(rect.left, rect.top, rect.right, rect.bottom),
                    canScrollForward = canForward,
                    canScrollBackward = canBackward,
                    checked = if (node.isCheckable) node.isChecked else null,
                    rangePercent = rangePercent,
                ),
            )
            val childCount = node.childCount
            for (i in 0 until childCount) {
                if (elements.size >= MAX_ELEMENTS) {
                    truncated = true
                    break
                }
                val child = node.getChild(i) ?: continue
                try {
                    walk(child, id, depth + 1)
                } finally {
                    recycle(child)
                }
            }
        }

        try {
            walk(root, parentId = null, depth = 0)
        } finally {
            recycle(root)
        }
        return ScreenSnapshot(
            packageName = pkg,
            elements = elements,
            takenAtMs = nowMs,
            truncated = truncated,
        )
    }

    @Suppress("DEPRECATION")
    private fun recycle(node: AccessibilityNodeInfo) = node.recycle()
}

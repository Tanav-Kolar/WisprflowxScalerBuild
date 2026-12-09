package app.showhow.sanitizer

import app.showhow.ScreenSnapshot
import app.showhow.UiElement
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

sealed interface SanitizeResult {
    /** [localMap] maps payload element number `n` -> [UiElement.id]; it stays on-device and is never serialized. */
    data class Ok(val payload: SanitizedScreen, val localMap: Map<Int, Int>) : SanitizeResult
    data class Blocked(val reason: String) : SanitizeResult
}

@Serializable
data class SanitizedScreen(
    val app: String,
    val elements: List<SanitizedElement>,
    val truncated: Boolean,
)

@Serializable
data class SanitizedElement(
    val n: Int,
    val role: String,
    val label: String,
)

/**
 * Pure-Kotlin on-device screen sanitizer. Not connected to any network in Spec 01.
 *
 * Accepted limitation (DEC-016): rule-based name detection cannot reliably spot a person's name
 * displayed outside [AppLists.PERSONAL_CONTENT_PACKAGES].
 */
object Sanitizer {
    private const val MAX_LABEL_LENGTH = 40

    private val urlRegex = Regex("""(?i)\b(?:https?://|www\.)\S+""")
    // Matches standard emails AND Indian UPI handles (e.g. rahul@okhdfcbank, 9876543210@ybl).
    private val emailOrUpiRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+""")
    // Matches +91-style Indian phone numbers before the generic 4+ digit rule.
    private val indiaPhoneRegex = Regex("""\+91[\s-]?\d(?:[\s-]?\d){7,}""")
    // Matches any run of 4 or more digits, with optional spaces or dashes between them.
    private val digitsRegex = Regex("""\d(?:[\s-]?\d){3,}""")
    private val whitespaceRegex = Regex("""\s+""")

    private val json = Json { encodeDefaults = true }

    fun toJson(payload: SanitizedScreen): String =
        json.encodeToString(SanitizedScreen.serializer(), payload)

    fun sanitize(
        screen: ScreenSnapshot,
        blockedPackages: Set<String> = AppLists.BLOCKED_PACKAGES,
        personalContentPackages: Set<String> = AppLists.PERSONAL_CONTENT_PACKAGES,
    ): SanitizeResult {
        // 1. Blocklist check: produce nothing else.
        if (screen.packageName in blockedPackages) {
            return SanitizeResult.Blocked("blocked_package")
        }

        val byId = screen.elements.associateBy { it.id }
        val childrenByParent = screen.elements
            .filter { it.parentId != null }
            .groupBy { it.parentId!! }

        // 2 & 3. Keep only clickable & visible elements; drop password nodes and clickable wrappers around password nodes.
        val actionable = screen.elements.filter { el ->
            el.clickable && el.visible && !el.password && !hasPasswordDescendant(el.id, childrenByParent)
        }

        // 4. Sort in reading order (top-to-bottom, then left-to-right) so n, <ITEM_k>, and <TEXT_n> are deterministic.
        val sorted = actionable.sortedWith(
            compareBy<UiElement>({ it.bounds.top }, { it.bounds.left }, { it.id }),
        )

        val isPersonalApp = screen.packageName in personalContentPackages
        val sanitizedElements = ArrayList<SanitizedElement>(sorted.size)
        val localMap = LinkedHashMap<Int, Int>(sorted.size)
        var itemCounter = 0

        sorted.forEachIndexed { index, el ->
            val n = index + 1
            val insideScrollable = hasScrollableAncestor(el, byId)

            val label = if (isPersonalApp && insideScrollable) {
                itemCounter++
                "<ITEM_$itemCounter>"
            } else {
                val raw = extractLabel(el, childrenByParent)
                val masked = maskLabel(raw)
                if (masked.length > MAX_LABEL_LENGTH) "<TEXT_$n>" else masked
            }

            sanitizedElements.add(
                SanitizedElement(
                    n = n,
                    role = deriveRole(el.className, insideScrollable),
                    label = label,
                ),
            )
            localMap[n] = el.id
        }

        return SanitizeResult.Ok(
            payload = SanitizedScreen(
                app = screen.packageName,
                elements = sanitizedElements,
                truncated = screen.truncated,
            ),
            localMap = localMap,
        )
    }

    private fun hasPasswordDescendant(rootId: Int, childrenByParent: Map<Int, List<UiElement>>): Boolean {
        val stack = ArrayDeque<UiElement>()
        childrenByParent[rootId]?.let { stack.addAll(it) }
        while (stack.isNotEmpty()) {
            val current = stack.removeFirst()
            if (current.password) return true
            childrenByParent[current.id]?.let { stack.addAll(it) }
        }
        return false
    }

    private fun hasScrollableAncestor(el: UiElement, byId: Map<Int, UiElement>): Boolean {
        var parentId = el.parentId
        var hops = 0
        while (parentId != null && hops < 50) {
            val parent = byId[parentId] ?: return false
            if (parent.scrollable) return true
            parentId = parent.parentId
            hops++
        }
        return false
    }

    private fun extractLabel(el: UiElement, childrenByParent: Map<Int, List<UiElement>>): String {
        val ownText = el.text?.trim().orEmpty()
        if (ownText.isNotEmpty()) return ownText
        val ownDesc = el.desc?.trim().orEmpty()
        if (ownDesc.isNotEmpty()) return ownDesc

        // Depth-first search for first non-empty text or desc among descendants.
        fun walk(id: Int): String? {
            val children = childrenByParent[id] ?: return null
            for (child in children) {
                if (child.password) continue
                val t = child.text?.trim().orEmpty()
                if (t.isNotEmpty()) return t
                val d = child.desc?.trim().orEmpty()
                if (d.isNotEmpty()) return d
                val nested = walk(child.id)
                if (nested != null) return nested
            }
            return null
        }

        return walk(el.id).orEmpty()
    }

    private fun maskLabel(raw: String): String {
        if (raw.isEmpty()) return ""
        var s = raw
        s = urlRegex.replace(s, "<URL>")
        s = emailOrUpiRegex.replace(s, "<EMAIL>")
        s = indiaPhoneRegex.replace(s, "<NUMBER>")
        s = digitsRegex.replace(s, "<NUMBER>")
        return whitespaceRegex.replace(s.trim(), " ")
    }

    private fun deriveRole(className: String, insideScrollable: Boolean): String {
        val simple = className.substringAfterLast('.').lowercase()
        return when {
            "edittext" in simple || "autocomplete" in simple -> "text_field"
            "checkbox" in simple || "checkedtextview" in simple -> "checkbox"
            "switch" in simple || "togglebutton" in simple -> "switch"
            "tab" in simple -> "tab"
            "imagebutton" in simple || "button" in simple -> "button"
            "imageview" in simple -> "image"
            insideScrollable -> "list_item"
            else -> "other"
        }
    }
}

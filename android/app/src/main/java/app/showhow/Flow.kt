package app.showhow

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Hint(
    val hi: String,
    val en: String,
    val ta: String? = null,
    val te: String? = null,
    val kn: String? = null,
    val ml: String? = null,
    val bn: String? = null,
    val mr: String? = null,
    val gu: String? = null,
    val pa: String? = null,
    val or: String? = null,
)

@Serializable
data class FlowTriggers(
    val hi: List<String>,
    val en: List<String>,
)

@Serializable
data class RecordedOn(
    val device: String,
    val android: String,
    val locale: String,
)

@Serializable
data class ElementMatcher(
    val viewId: String? = null,
    val textAny: List<String>? = null,
    val descAny: List<String>? = null,
    val textContains: String? = null,
    val className: String? = null,
    val index: Int? = null,
)

@Serializable
data class StateEquals(
    val viewId: String,
    val desc: String,
)

@Serializable
data class ScreenSpec(
    @SerialName("package")
    val packageName: String,
    val anchor: ElementMatcher? = null,
    val stateEquals: StateEquals? = null,
)

@Serializable
data class FlowStep(
    val id: String,
    val screen: ScreenSpec,
    val target: ElementMatcher,
    val hint: Hint,
    val hintSlow: Hint? = null,
    val wrongTapHint: Hint? = null,
    val notFoundHint: Hint? = null,
    val completeOn: String? = null,
)

@Serializable
data class Flow(
    val id: String,
    val version: Int,
    val title: Hint,
    val triggers: FlowTriggers,
    val recordedOn: RecordedOn,
    val steps: List<FlowStep>,
)

object FlowParser {
    private val json = Json {
        ignoreUnknownKeys = false
        explicitNulls = false
    }

    fun parse(rawJson: String): Flow = json.decodeFromString(Flow.serializer(), rawJson)
}

/** Pure-Kotlin element matcher and clickable-ancestor resolver. */
object Matcher {
    fun matchesElement(element: UiElement, matcher: ElementMatcher): Boolean {
        if (matcher.viewId != null && element.viewId != matcher.viewId) return false
        if (matcher.className != null && element.className != matcher.className) return false
        if (matcher.textContains != null) {
            val t = element.text ?: return false
            if (!t.contains(matcher.textContains, ignoreCase = true)) return false
        }
        val hasTextAny = !matcher.textAny.isNullOrEmpty()
        val hasDescAny = !matcher.descAny.isNullOrEmpty()
        if (hasTextAny && hasDescAny) {
            val textOk = matchesAnyExact(element.text, matcher.textAny!!)
            val descOk = matchesAnyExact(element.desc, matcher.descAny!!)
            if (!textOk && !descOk) return false
        } else if (hasTextAny) {
            if (!matchesAnyExact(element.text, matcher.textAny!!)) return false
        } else if (hasDescAny) {
            if (!matchesAnyExact(element.desc, matcher.descAny!!)) return false
        }
        return true
    }

    /** Returns the first visible matching element (or the Nth if [ElementMatcher.index] is set). */
    fun findMatch(snapshot: ScreenSnapshot, matcher: ElementMatcher): UiElement? {
        val visibleMatches = snapshot.elements.filter { it.visible && matchesElement(it, matcher) }
        val idx = matcher.index ?: 0
        return visibleMatches.getOrNull(idx)
    }

    /**
     * If the matched element is not clickable, walk up [UiElement.parentId] to the nearest
     * clickable ancestor (e.g. a Settings row container wrapping a non-clickable TextView).
     */
    fun resolveRingTarget(snapshot: ScreenSnapshot, matched: UiElement): UiElement {
        if (matched.clickable) return matched
        var cursor: UiElement? = matched
        var hops = 0
        while (cursor?.parentId != null && hops < SnapshotCapture.MAX_DEPTH) {
            val parent = snapshot.elementById(cursor.parentId!!) ?: break
            if (parent.clickable) return parent
            cursor = parent
            hops++
        }
        return matched
    }

    fun findRingTarget(snapshot: ScreenSnapshot, matcher: ElementMatcher): UiElement? {
        val matched = findMatch(snapshot, matcher) ?: return null
        return resolveRingTarget(snapshot, matched)
    }

    /**
     * Evaluates `screen.stateEquals` against visible elements (or any matching viewId element)
     * in [snapshot]. Supports exact `desc` as well as `"amount:nonzero"`.
     */
    fun matchesState(snapshot: ScreenSnapshot, stateEquals: StateEquals): Boolean {
        val el = snapshot.elements.firstOrNull { it.visible && it.viewId == stateEquals.viewId }
            ?: snapshot.elements.firstOrNull { it.viewId == stateEquals.viewId }
            ?: return false
        val actual = el.desc ?: return false
        if (stateEquals.desc == "amount:nonzero") {
            if (!actual.startsWith("amount:")) return false
            val num = actual.removePrefix("amount:").toLongOrNull() ?: return false
            return num > 0L
        }
        return actual == stateEquals.desc
    }

    private fun matchesAnyExact(value: String?, candidates: List<String>): Boolean {
        val trimmed = value?.trim() ?: return false
        if (trimmed.isEmpty()) return false
        return candidates.any { it.trim().equals(trimmed, ignoreCase = true) }
    }
}

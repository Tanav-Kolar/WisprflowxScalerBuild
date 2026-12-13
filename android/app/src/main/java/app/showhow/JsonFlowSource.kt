package app.showhow

import app.showhow.sanitizer.AppLists
import app.showhow.sanitizer.ScreenBlock

/**
 * Tier-1 [StepSource] backed by a verified local [Flow].
 * Uses stateless re-sync on each settled snapshot for both forward progression and recovery.
 */
class JsonFlowSource(
    val flow: Flow,
    private val blockedPackages: Set<String> = AppLists.BLOCKED_PACKAGES,
    private val homePackage: String? = null,
    private val blockedScreens: List<ScreenBlock> = AppLists.BLOCKED_SCREENS,
) : StepSource {

    override fun next(session: SessionState, screen: ScreenSnapshot): StepDecision {
        if (AppLists.blockReason(screen, blockedPackages, blockedScreens) != null) return StepDecision.Blocked
        if (flow.steps.isEmpty()) return StepDecision.Done

        val i = session.stepIndex.coerceIn(0, flow.steps.lastIndex)

        // 1. Scan forward (i+1 .. last): user tapped correctly or skipped ahead.
        for (k in (i + 1)..flow.steps.lastIndex) {
            if (!screenMatches(k, i, screen)) continue
            if (flow.steps[k].completeOn == "screen") {
                return StepDecision.Done
            }
            val target = Matcher.findRingTarget(screen, flow.steps[k].target)
            if (target != null) {
                return showDecision(k, target.id)
            }
        }

        // 2. Wildcard-to-concrete package transition (CHG-001):
        // If step i is "*" (launcher) and we are already inside step i+1's concrete package,
        // advance directly to i+1 so a toolbar title like "Settings" cannot trap step 0.
        val currentStep = flow.steps[i]
        if (currentStep.screen.packageName == "*" && i + 1 <= flow.steps.lastIndex) {
            val nextStep = flow.steps[i + 1]
            if (nextStep.screen.packageName != "*" && nextStep.screen.packageName == screen.packageName) {
                return StepDecision.NotFound(
                    stepId = nextStep.id,
                    hint = nextStep.notFoundHint,
                    canScroll = hasVisibleScrollable(screen),
                )
            }
        }

        // 3. Current step i.
        if (screenMatches(i, i, screen)) {
            if (currentStep.completeOn == "screen") {
                return StepDecision.Done
            }
            val target = Matcher.findRingTarget(screen, currentStep.target)
            if (target != null) {
                return showDecision(i, target.id)
            }
        }

        // 4. Scan backward (i-1 downTo 0): user pressed Back.
        for (k in (i - 1) downTo 0) {
            if (!screenMatches(k, i, screen)) continue
            if (flow.steps[k].completeOn == "screen") {
                return StepDecision.Done
            }
            val target = Matcher.findRingTarget(screen, flow.steps[k].target)
            if (target != null) {
                return showDecision(k, target.id)
            }
        }

        // 5. Off-path if foreground app doesn't match the expected package (or launcher when step is "*").
        val expectedPkg = currentStep.screen.packageName
        if (expectedPkg != "*" && screen.packageName.isNotEmpty() && screen.packageName != expectedPkg) {
            return StepDecision.OffPath
        }
        if (expectedPkg == "*" && homePackage != null && screen.packageName.isNotEmpty() && screen.packageName != homePackage) {
            return StepDecision.OffPath
        }

        // 6. On the right screen (or wildcard), target just isn't visible right now.
        return StepDecision.NotFound(
            stepId = currentStep.id,
            hint = currentStep.notFoundHint,
            canScroll = hasVisibleScrollable(screen),
        )
    }

    override fun onInteraction(
        session: SessionState,
        screen: ScreenSnapshot,
        interaction: UiInteraction,
    ): StepDecision? {
        if (AppLists.blockReason(screen, blockedPackages, blockedScreens) != null) return null
        if (flow.steps.isEmpty()) return null
        val lastIndex = flow.steps.lastIndex
        if (session.stepIndex != lastIndex) return null
        val lastStep = flow.steps[lastIndex]
        if (lastStep.completeOn != "interaction") return null
        if (!screenMatches(lastIndex, lastIndex, screen)) return null

        val syntheticElement = UiElement(
            id = -1,
            parentId = null,
            className = interaction.className,
            viewId = interaction.viewId,
            text = interaction.text,
            desc = interaction.desc,
            clickable = true,
            scrollable = false,
            password = false,
            visible = true,
            bounds = interaction.bounds,
        )
        if (Matcher.matchesElement(syntheticElement, lastStep.target)) {
            return StepDecision.Done
        }

        val ringTarget = Matcher.findRingTarget(screen, lastStep.target)
        if (ringTarget != null && ringTarget.bounds.contains(interaction.bounds)) {
            return StepDecision.Done
        }
        return null
    }

    override fun updateSession(session: SessionState, decision: StepDecision): SessionState = when (decision) {
        is StepDecision.Show -> {
            val idx = flow.steps.indexOfFirst { it.id == decision.stepId }
                .takeIf { it >= 0 } ?: session.stepIndex
            val history = if (session.history.lastOrNull() == decision.stepId) {
                session.history
            } else {
                (session.history + decision.stepId).takeLast(20)
            }
            session.copy(stepIndex = idx, history = history)
        }
        is StepDecision.NotFound -> {
            val idx = flow.steps.indexOfFirst { it.id == decision.stepId }
                .takeIf { it >= 0 } ?: session.stepIndex
            session.copy(stepIndex = idx)
        }
        else -> session
    }

    private fun screenMatches(candidateIndex: Int, currentIndex: Int, screen: ScreenSnapshot): Boolean {
        val step = flow.steps[candidateIndex]
        val pkg = step.screen.packageName
        if (pkg == "*") {
            // Wildcard step is only eligible from steps 0 or 1, and not when already inside next step's concrete package.
            if (currentIndex > 1) return false
            val nextPkg = flow.steps.getOrNull(candidateIndex + 1)?.screen?.packageName
            if (nextPkg != null && nextPkg != "*" && screen.packageName == nextPkg) return false
        } else if (screen.packageName != pkg) {
            return false
        }
        val anchor = step.screen.anchor
        if (anchor != null && Matcher.findMatch(screen, anchor) == null) return false
        val stateEq = step.screen.stateEquals
        if (stateEq != null && !Matcher.matchesState(screen, stateEq)) return false
        return true
    }

    private fun showDecision(index: Int, targetElementId: Int): StepDecision.Show {
        val step = flow.steps[index]
        return StepDecision.Show(
            stepId = step.id,
            targetElementId = targetElementId,
            hint = step.hint,
            isLast = index == flow.steps.lastIndex,
            hintSlow = step.hintSlow,
            wrongTapHint = step.wrongTapHint,
        )
    }

    private fun hasVisibleScrollable(screen: ScreenSnapshot): Boolean =
        screen.elements.any { it.scrollable && it.visible }
}

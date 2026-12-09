package app.showhow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StepEngineTest {
    private val sampleFlow = Flow(
        id = "settings-text-size",
        version = 1,
        title = Hint("अक्षर बड़े करें", "Make text bigger"),
        triggers = FlowTriggers(listOf("अक्षर बड़े करो"), listOf("bigger text")),
        recordedOn = RecordedOn("test", "14", "en-IN"),
        steps = listOf(
            FlowStep(
                id = "open-settings",
                screen = ScreenSpec("*"),
                target = ElementMatcher(textAny = listOf("Settings")),
                hint = Hint("Settings खोलिए", "Open Settings"),
                notFoundHint = Hint("होम स्क्रीन पर Settings ढूँढिए", "Find Settings on home screen"),
            ),
            FlowStep(
                id = "open-display",
                screen = ScreenSpec("com.android.settings"),
                target = ElementMatcher(textAny = listOf("Display")),
                hint = Hint("Display दबाइए", "Tap Display"),
            ),
            FlowStep(
                id = "open-font-size",
                screen = ScreenSpec("com.android.settings"),
                target = ElementMatcher(textAny = listOf("Font size")),
                hint = Hint("Font size दबाइए", "Tap Font size"),
            ),
            FlowStep(
                id = "adjust-font-size",
                screen = ScreenSpec(
                    packageName = "com.android.settings",
                    anchor = ElementMatcher(textAny = listOf("Preview")),
                ),
                target = ElementMatcher(textAny = listOf("Make larger")),
                hint = Hint("बड़ा कीजिए", "Make larger"),
                completeOn = "interaction",
            ),
        ),
    )

    private fun snap(pkg: String, vararg elements: UiElement) =
        ScreenSnapshot(pkg, elements.toList(), takenAtMs = 1_000L)

    private fun el(
        id: Int,
        text: String? = null,
        clickable: Boolean = true,
        scrollable: Boolean = false,
        bounds: Rect4 = Rect4(10, id * 100 + 10, 400, id * 100 + 90),
    ) = UiElement(
        id = id,
        parentId = null,
        className = "android.widget.TextView",
        viewId = null,
        text = text,
        desc = null,
        clickable = clickable,
        scrollable = scrollable,
        password = false,
        visible = true,
        bounds = bounds,
    )

    @Test
    fun normalForwardProgressAndLastStepInteraction() {
        val engine = StepEngine(sampleFlow.id, JsonFlowSource(sampleFlow))

        val d0 = engine.onSnapshot(snap("com.google.launcher", el(0, "Settings")))
        assertTrue(d0 is StepDecision.Show && d0.stepId == "open-settings" && !d0.isLast)

        val d1 = engine.onSnapshot(snap("com.android.settings", el(0, "Display")))
        assertTrue(d1 is StepDecision.Show && d1.stepId == "open-display" && !d1.isLast)

        val d2 = engine.onSnapshot(snap("com.android.settings", el(0, "Font size")))
        assertTrue(d2 is StepDecision.Show && d2.stepId == "open-font-size" && !d2.isLast)

        val d3 = engine.onSnapshot(
            snap("com.android.settings", el(0, "Preview", clickable = false), el(1, "Make larger")),
        )
        assertTrue(d3 is StepDecision.Show && d3.stepId == "adjust-font-size" && d3.isLast)

        val done = engine.onInteraction(
            UiInteraction(
                kind = InteractionKind.CLICK,
                className = "android.widget.Button",
                viewId = null,
                text = "Make larger",
                desc = null,
                bounds = Rect4(20, 120, 100, 150),
            ),
        )
        assertEquals(StepDecision.Done, done)
        assertFalse(engine.isActive)
    }

    @Test
    fun userSkipsAheadAndPressesBack() {
        val engine = StepEngine(sampleFlow.id, JsonFlowSource(sampleFlow))

        // Start on home screen (step 0)
        engine.onSnapshot(snap("com.google.launcher", el(0, "Settings")))
        // User jumps directly to Font size screen (step 2)
        val skipped = engine.onSnapshot(snap("com.android.settings", el(0, "Font size")))
        assertTrue(skipped is StepDecision.Show && skipped.stepId == "open-font-size")
        assertEquals(2, engine.session.stepIndex)

        // User presses Back to Display screen (step 1)
        val back = engine.onSnapshot(snap("com.android.settings", el(0, "Display")))
        assertTrue(back is StepDecision.Show && back.stepId == "open-display")
        assertEquals(1, engine.session.stepIndex)

        // User presses Back again to home screen (step 0)
        val backHome = engine.onSnapshot(snap("com.google.launcher", el(0, "Settings")))
        assertTrue(backHome is StepDecision.Show && backHome.stepId == "open-settings")
        assertEquals(0, engine.session.stepIndex)
    }

    @Test
    fun wildcardToConcretePackageTransitionDoesNotRingSettingsToolbar() {
        val engine = StepEngine(sampleFlow.id, JsonFlowSource(sampleFlow))
        engine.onSnapshot(snap("com.google.launcher", el(0, "Settings")))

        // Settings opens, "Display" is below the fold, and the toolbar says "Settings".
        val d = engine.onSnapshot(
            snap(
                "com.android.settings",
                el(0, "Settings", clickable = false),
                el(1, "Network & internet", scrollable = true),
            ),
        )
        assertTrue(d is StepDecision.NotFound && d.stepId == "open-display" && d.canScroll)
        assertEquals(1, engine.session.stepIndex)
    }

    @Test
    fun wildcardStepIsNotMatchedBackwardFromDeepStep() {
        val engine = StepEngine(sampleFlow.id, JsonFlowSource(sampleFlow))
        // Advance to step 2 (open-font-size)
        engine.onSnapshot(snap("com.android.settings", el(0, "Font size")))
        assertEquals(2, engine.session.stepIndex)

        // User switches to another app that happens to have a "Settings" button
        val d = engine.onSnapshot(snap("com.example.otherapp", el(0, "Settings")))
        assertEquals(StepDecision.OffPath, d)
    }

    @Test
    fun notFoundWithAndWithoutScrollableElement() {
        val engine = StepEngine(sampleFlow.id, JsonFlowSource(sampleFlow))
        engine.onSnapshot(snap("com.android.settings", el(0, "Display")))

        val withScroll = engine.onSnapshot(snap("com.android.settings", el(0, "Battery", scrollable = true)))
        assertTrue(withScroll is StepDecision.NotFound && withScroll.canScroll)

        val withoutScroll = engine.onSnapshot(snap("com.android.settings", el(0, "Battery", scrollable = false)))
        assertTrue(withoutScroll is StepDecision.NotFound && !withoutScroll.canScroll)
    }

    @Test
    fun blockedPackageReturnsBlocked() {
        val engine = StepEngine(sampleFlow.id, JsonFlowSource(sampleFlow))
        val d = engine.onSnapshot(snap("com.phonepe.app", el(0, "Pay")))
        assertEquals(StepDecision.Blocked, d)
    }

    @Test
    fun anchorMustMatchForStepToActivate() {
        val engine = StepEngine(sampleFlow.id, JsonFlowSource(sampleFlow))
        engine.onSnapshot(snap("com.android.settings", el(0, "Font size")))
        // "Make larger" appears WITHOUT the "Preview" anchor -> must not jump to adjust-font-size
        val d = engine.onSnapshot(snap("com.android.settings", el(0, "Make larger")))
        assertTrue(d is StepDecision.NotFound && d.stepId == "open-font-size")
    }

    @Test
    fun openingThirdPartyAppOnWildcardStepReturnsOffPathWhenHomePackageKnown() {
        val engine = StepEngine(
            sampleFlow.id,
            JsonFlowSource(sampleFlow, homePackage = "com.google.android.apps.nexuslauncher"),
        )
        // User opens Pinterest instead of Settings while on step 0
        val d = engine.onSnapshot(snap("com.pinterest", el(0, "Home decor")))
        assertEquals(StepDecision.OffPath, d)
    }
}

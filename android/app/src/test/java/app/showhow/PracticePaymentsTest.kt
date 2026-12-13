package app.showhow

import app.showhow.practice.PracticeCopy
import app.showhow.practice.PracticeGuard
import app.showhow.practice.PracticeKeypadBuffer
import app.showhow.practice.WrongTapFormatter
import app.showhow.sanitizer.AppLists
import app.showhow.voice.PracticeCommand
import app.showhow.voice.VoiceCommands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PracticePaymentsTest {
    private fun loadFlow(name: String): Flow {
        val file = listOf(
            File("../../flows/$name"),
            File("../flows/$name"),
            File("flows/$name"),
        ).firstOrNull { it.isFile } ?: File("../../flows/$name")
        assertTrue("Expected flow file at ${file.absolutePath}", file.isFile)
        return FlowParser.parse(file.readText())
    }

    private fun snap(packageName: String = "app.showhow", elements: List<UiElement>) =
        ScreenSnapshot(takenAtMs = 0L, packageName = packageName, elements = elements)

    private fun element(
        id: Int,
        viewId: String,
        text: String? = null,
        desc: String? = null,
        clickable: Boolean = true,
    ) = UiElement(
        id = id,
        parentId = null,
        className = "android.widget.Button",
        viewId = viewId,
        text = text,
        desc = desc,
        clickable = clickable,
        scrollable = false,
        password = false,
        visible = true,
        bounds = Rect4(0, 0, 100, 100),
    )

    @Test
    fun voiceCommands_classifyAllPracticeCommandsAndGateContext() {
        // Basic lesson commands
        assertEquals(PracticeCommand.REPEAT, VoiceCommands.classifyPractice("दोबारा बोलो", questionPending = false, scamDrillPending = false))
        assertEquals(PracticeCommand.REPEAT, VoiceCommands.classifyPractice("repeat", questionPending = false, scamDrillPending = false))
        assertEquals(PracticeCommand.SLOWER, VoiceCommands.classifyPractice("समझ नहीं आया", questionPending = false, scamDrillPending = false))
        assertEquals(PracticeCommand.SLOWER, VoiceCommands.classifyPractice("धीरे बोलो", questionPending = false, scamDrillPending = false))
        assertEquals(PracticeCommand.STOP, VoiceCommands.classifyPractice("रुको", questionPending = false, scamDrillPending = false))
        assertEquals(PracticeCommand.STOP, VoiceCommands.classifyPractice("stop", questionPending = false, scamDrillPending = false))
        assertEquals(PracticeCommand.RESTART, VoiceCommands.classifyPractice("शुरू से", questionPending = false, scamDrillPending = false))

        // Yes/No ONLY accepted when a question is pending
        assertEquals(PracticeCommand.NONE, VoiceCommands.classifyPractice("हाँ", questionPending = false, scamDrillPending = false))
        assertEquals(PracticeCommand.YES, VoiceCommands.classifyPractice("हाँ", questionPending = true, scamDrillPending = false))
        assertEquals(PracticeCommand.NO, VoiceCommands.classifyPractice("नहीं", questionPending = true, scamDrillPending = false))

        // Scam drill answers ONLY when scamDrillPending == true
        assertEquals(PracticeCommand.NONE, VoiceCommands.classifyPractice("मना करूँगा", questionPending = true, scamDrillPending = false))
        assertEquals(PracticeCommand.SCAM_DECLINE, VoiceCommands.classifyPractice("मना करूँगा", questionPending = true, scamDrillPending = true))
        assertEquals(PracticeCommand.SCAM_DECLINE, VoiceCommands.classifyPractice("नहीं डालूँगा", questionPending = true, scamDrillPending = true))
        assertEquals(PracticeCommand.SCAM_FALL, VoiceCommands.classifyPractice("PIN डालूँगा", questionPending = true, scamDrillPending = true))
        assertEquals(PracticeCommand.SCAM_FALL, VoiceCommands.classifyPractice("पैसे ले लूँगा", questionPending = true, scamDrillPending = true))

        // Noisy near-miss / TV chatter does not trigger
        assertEquals(PracticeCommand.NONE, VoiceCommands.classifyPractice("आज मौसम बहुत अच्छा है टीवी पर", questionPending = true, scamDrillPending = false))
    }

    @Test
    fun matcher_evaluatesStateEqualsForEmptyNonzeroAndPin() {
        val emptyAmount = snap(
            elements = listOf(
                element(1, "app.showhow:id/practice_amount_root", clickable = false),
                element(2, "app.showhow:id/practice_amount_display", text = "₹ 0", desc = "amount:", clickable = false),
            ),
        )
        assertTrue(Matcher.matchesState(emptyAmount, StateEquals("app.showhow:id/practice_amount_display", "amount:")))
        assertFalse(Matcher.matchesState(emptyAmount, StateEquals("app.showhow:id/practice_amount_display", "amount:nonzero")))

        val enteredAmount = snap(
            elements = listOf(
                element(1, "app.showhow:id/practice_amount_root", clickable = false),
                element(2, "app.showhow:id/practice_amount_display", text = "₹ 500", desc = "amount:500", clickable = false),
            ),
        )
        assertFalse(Matcher.matchesState(enteredAmount, StateEquals("app.showhow:id/practice_amount_display", "amount:")))
        assertTrue(Matcher.matchesState(enteredAmount, StateEquals("app.showhow:id/practice_amount_display", "amount:nonzero")))

        val pin2 = snap(
            elements = listOf(element(1, "app.showhow:id/practice_pin_dots", desc = "pin:2", clickable = false)),
        )
        assertTrue(Matcher.matchesState(pin2, StateEquals("app.showhow:id/practice_pin_dots", "pin:2")))
        assertFalse(Matcher.matchesState(pin2, StateEquals("app.showhow:id/practice_pin_dots", "pin:3")))
    }

    @Test
    fun engine_progressesThroughFlexibleAmountAndResyncsOnEraseAndPin() {
        val flow = loadFlow("practice-send-money.json")
        val engine = StepEngine(flow.id, JsonFlowSource(flow))

        // 1. Home -> Ramesh
        val dHome = engine.onSnapshot(
            snap(
                elements = listOf(
                    element(1, "app.showhow:id/practice_home_root", clickable = false),
                    element(2, "app.showhow:id/contact_ramesh", text = "Ramesh"),
                ),
            ),
        )
        assertTrue(dHome is StepDecision.Show)
        assertEquals("pick-payee", (dHome as StepDecision.Show).stepId)
        assertTrue(dHome.hintSlow != null)

        // 2. Chat -> Pay
        val dChat = engine.onSnapshot(
            snap(
                elements = listOf(
                    element(1, "app.showhow:id/practice_chat_root", clickable = false),
                    element(2, "app.showhow:id/btn_chat_pay", text = "Pay"),
                ),
            ),
        )
        assertEquals("chat-pay", (dChat as StepDecision.Show).stepId)

        // 3. Amount empty -> key_1
        val dAmtEmpty = engine.onSnapshot(
            snap(
                elements = listOf(
                    element(1, "app.showhow:id/practice_amount_root", clickable = false),
                    element(2, "app.showhow:id/practice_amount_display", desc = "amount:", clickable = false),
                    element(3, "app.showhow:id/key_1", text = "1"),
                    element(4, "app.showhow:id/btn_amount_next"),
                ),
            ),
        )
        assertEquals("amount-enter", (dAmtEmpty as StepDecision.Show).stepId)

        // 4. Amount entered (flexible: 500) -> btn_amount_next
        val dAmt500 = engine.onSnapshot(
            snap(
                elements = listOf(
                    element(1, "app.showhow:id/practice_amount_root", clickable = false),
                    element(2, "app.showhow:id/practice_amount_display", desc = "amount:500", clickable = false),
                    element(3, "app.showhow:id/key_1", text = "1"),
                    element(4, "app.showhow:id/btn_amount_next"),
                ),
            ),
        )
        assertEquals("amount-next", (dAmt500 as StepDecision.Show).stepId)

        // 5. User erases back to empty -> re-syncs backward to amount-enter
        val dAmtErased = engine.onSnapshot(
            snap(
                elements = listOf(
                    element(1, "app.showhow:id/practice_amount_root", clickable = false),
                    element(2, "app.showhow:id/practice_amount_display", desc = "amount:", clickable = false),
                    element(3, "app.showhow:id/key_1", text = "1"),
                    element(4, "app.showhow:id/btn_amount_next"),
                ),
            ),
        )
        assertEquals("amount-enter", (dAmtErased as StepDecision.Show).stepId)

        // 6. PIN pin:3 -> key_4, then Success -> Done
        val dPin3 = engine.onSnapshot(
            snap(
                elements = listOf(
                    element(1, "app.showhow:id/practice_pin_root", clickable = false),
                    element(2, "app.showhow:id/practice_pin_dots", desc = "pin:3", clickable = false),
                    element(3, "app.showhow:id/key_4", text = "4"),
                ),
            ),
        )
        assertEquals("pin-4", (dPin3 as StepDecision.Show).stepId)

        val dDone = engine.onSnapshot(
            snap(
                elements = listOf(
                    element(1, "app.showhow:id/practice_success_anchor", clickable = false),
                ),
            ),
        )
        assertEquals(StepDecision.Done, dDone)
    }

    @Test
    fun wrongTapFormatter_substitutesPracticeLabelAndRedactsNonPracticePackages() {
        val stepHint = Hint(
            hi = "कोई बात नहीं। यह %s है। चमकते घेरे वाले Ramesh पर दबाइए।",
            en = "No worries, that is %s. Tap Ramesh.",
        )
        val practiceHint = WrongTapFormatter.format(
            isPracticePackage = true,
            tappedLabel = "Sunita",
            stepWrongTapHint = stepHint,
        )
        assertTrue(practiceHint.hi.contains("Sunita"))
        assertTrue(practiceHint.en.contains("Sunita"))

        val otherAppHint = WrongTapFormatter.format(
            isPracticePackage = false,
            tappedLabel = "Private Contact Name",
            stepWrongTapHint = stepHint,
        )
        assertFalse(otherAppHint.hi.contains("Private Contact Name"))
        assertFalse(otherAppHint.en.contains("Private Contact Name"))
    }

    @Test
    fun recapRelationExtraction_returnsOnlyWhitelistedWords() {
        assertEquals("भाई", PracticeCopy.extractRelationWord("भाई को पैसे भेजने हैं")?.hi)
        assertEquals("your brother", PracticeCopy.extractRelationWord("send money to my brother")?.en)
        assertEquals("बेटा", PracticeCopy.extractRelationWord("beta ko 500 bhejo")?.hi)
        assertNull(PracticeCopy.extractRelationWord("Ramesh ko <NUMBER> bhejo"))
        assertNull(PracticeCopy.extractRelationWord("pay <EMAIL>"))
    }

    @Test
    fun blocklistAndSelfPackageAllowlist_keepRealUpiBlockedAndOnlyPracticeAllowed() {
        assertFalse("app.showhow" in AppLists.BLOCKED_PACKAGES)
        assertTrue("com.google.android.apps.nbu.paisa.user" in AppLists.BLOCKED_PACKAGES)
        assertTrue("com.phonepe.app" in AppLists.BLOCKED_PACKAGES)
        assertTrue("net.one97.paytm" in AppLists.BLOCKED_PACKAGES)
        assertTrue("in.org.npci.upiapp" in AppLists.BLOCKED_PACKAGES)

        val practiceSnap = snap(
            elements = listOf(element(1, "app.showhow:id/practice_home_root", clickable = false)),
        )
        val mainSnap = snap(
            elements = listOf(element(1, "app.showhow:id/main_home_btn")),
        )
        assertTrue(PracticeGuard.shouldProcessSelfPackageSnapshot(isPracticeForeground = true, practiceSnap))
        assertFalse(PracticeGuard.shouldProcessSelfPackageSnapshot(isPracticeForeground = false, practiceSnap))
        assertFalse(PracticeGuard.shouldProcessSelfPackageSnapshot(isPracticeForeground = true, mainSnap))
    }

    @Test
    fun keypadBuffer_clearsDigitsCleanly() {
        val buf = PracticeKeypadBuffer(maxLength = 4)
        buf.appendDigit('1')
        buf.appendDigit('2')
        buf.appendDigit('3')
        assertEquals("123", buf.value)
        assertEquals(3, buf.length)
        buf.clear()
        assertEquals("", buf.value)
        assertEquals(0, buf.length)
    }
}

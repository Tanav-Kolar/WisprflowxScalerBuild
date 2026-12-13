package app.showhow.practice

import android.animation.ObjectAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import app.showhow.AppLang
import app.showhow.PracticeOfferMode
import app.showhow.Prefs
import app.showhow.R
import app.showhow.ShowhowService
import app.showhow.textFor

/**
 * Safe in-APK payment practice sandbox ("Abhyas Pay") for Spec 07.
 * Built strictly with plain Android Views (no Compose, no EditText, zero autofill/clipboard).
 * Practice UI stays natively in English (matching real Indian UPI apps for skill transfer)
 * while Showhow's overlay, voice, banner, and Confidence Card speak in the user's chosen AppLang.
 */
class PracticePayActivity : ComponentActivity(), PracticeHost {

    private enum class Screen {
        HOME,
        CHAT,
        AMOUNT,
        CONFIRM,
        PIN,
        SUCCESS,
        SCAM,
        SCAM_DECLINED,
        RECAP,
    }

    private lateinit var screenContainer: FrameLayout
    private lateinit var bannerView: View
    private lateinit var bannerTextView: TextView
    private lateinit var soloBannerView: TextView

    private val amountBuffer = PracticeKeypadBuffer(maxLength = 5)
    private val pinBuffer = PracticeKeypadBuffer(maxLength = 4)

    private var offerMode: PracticeOfferMode = PracticeOfferMode.DO_NOW
    private var relationWord: RelationWord? = null
    private var currentScreen: Screen = Screen.HOME
    private var isSoloRun: Boolean = false
    private var hadScamTrap: Boolean = false
    private var isScamTrappedUi: Boolean = false

    override fun attachBaseContext(newBase: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            super.attachBaseContext(Prefs.localizedContext(newBase))
        } else {
            super.attachBaseContext(newBase)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        setContentView(R.layout.activity_practice_pay)

        offerMode = if (intent.getStringExtra(EXTRA_MODE) == MODE_LEARN) {
            PracticeOfferMode.LEARN
        } else {
            PracticeOfferMode.DO_NOW
        }
        val relHi = intent.getStringExtra(EXTRA_REL_HI)
        val relEn = intent.getStringExtra(EXTRA_REL_EN)
        relationWord = if (!relHi.isNullOrBlank() && !relEn.isNullOrBlank()) {
            RelationWord(relHi, relEn)
        } else {
            null
        }
        PracticeBridge.currentOfferMode = offerMode
        PracticeBridge.currentRelationWord = relationWord

        bannerView = findViewById(R.id.practice_banner)
        bannerTextView = findViewById(R.id.practice_banner_text)
        soloBannerView = findViewById(R.id.practice_solo_banner)
        screenContainer = findViewById(R.id.practice_screen_container)

        bannerTextView.text = localizedPracticeBanner()
        applyStripeBackground(bannerView)
        PracticeBridge.attach(this)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    handleBackNavigation()
                }
            },
        )

        startSendLesson(solo = false)
    }

    override fun onResume() {
        super.onResume()
        isForeground = true
        ShowhowService.refreshCurrentScreen()
    }

    override fun onPause() {
        isForeground = false
        super.onPause()
    }

    override fun onDestroy() {
        isForeground = false
        amountBuffer.clear()
        pinBuffer.clear()
        PracticeBridge.detach(this)
        ShowhowService.stopPracticeSession()
        super.onDestroy()
    }

    private fun startSendLesson(solo: Boolean) {
        isSoloRun = solo
        amountBuffer.clear()
        pinBuffer.clear()
        hadScamTrap = false
        isScamTrappedUi = false
        soloBannerView.visibility = if (solo) View.VISIBLE else View.GONE
        if (solo) {
            soloBannerView.text = localizedSoloBanner()
        }
        ShowhowService.startPracticeSendSession(soloMode = solo)
        showScreen(Screen.HOME)
    }

    private fun handleBackNavigation() {
        when (currentScreen) {
            Screen.PIN -> showScreen(Screen.CONFIRM)
            Screen.CONFIRM -> showScreen(Screen.AMOUNT)
            Screen.AMOUNT -> showScreen(Screen.CHAT)
            Screen.CHAT -> showScreen(Screen.HOME)
            Screen.SCAM -> showScreen(Screen.SUCCESS)
            Screen.SCAM_DECLINED -> showScreen(Screen.RECAP)
            Screen.HOME, Screen.SUCCESS, Screen.RECAP -> finish()
        }
    }

    private fun showScreen(screen: Screen) {
        currentScreen = screen
        screenContainer.removeAllViews()
        bannerView.visibility = if (screen == Screen.RECAP) View.GONE else View.VISIBLE
        if (screen == Screen.RECAP || screen == Screen.SCAM || screen == Screen.SCAM_DECLINED || screen == Screen.SUCCESS) {
            soloBannerView.visibility = View.GONE
        } else if (isSoloRun) {
            soloBannerView.visibility = View.VISIBLE
        }

        val inflater = LayoutInflater.from(this)
        when (screen) {
            Screen.HOME -> {
                val v = inflater.inflate(R.layout.practice_screen_home, screenContainer, false)
                bindHome(v)
                screenContainer.addView(v)
            }
            Screen.CHAT -> {
                val v = inflater.inflate(R.layout.practice_screen_chat, screenContainer, false)
                bindChat(v)
                screenContainer.addView(v)
            }
            Screen.AMOUNT -> {
                val v = inflater.inflate(R.layout.practice_screen_amount, screenContainer, false)
                bindAmount(v)
                screenContainer.addView(v)
            }
            Screen.CONFIRM -> {
                val v = inflater.inflate(R.layout.practice_screen_confirm, screenContainer, false)
                bindConfirm(v)
                screenContainer.addView(v)
            }
            Screen.PIN -> {
                val v = inflater.inflate(R.layout.practice_screen_pin, screenContainer, false)
                bindPin(v)
                screenContainer.addView(v)
            }
            Screen.SUCCESS -> {
                val v = inflater.inflate(R.layout.practice_screen_success, screenContainer, false)
                bindSuccess(v)
                screenContainer.addView(v)
                ShowhowService.onPracticeSendCompleted(isSolo = isSoloRun)
            }
            Screen.SCAM -> {
                val v = inflater.inflate(R.layout.practice_screen_scam, screenContainer, false)
                bindScam(v)
                screenContainer.addView(v)
                ShowhowService.onPracticeScamShown()
            }
            Screen.SCAM_DECLINED -> {
                val v = inflater.inflate(R.layout.practice_screen_scam_declined, screenContainer, false)
                bindScamDeclined(v)
                screenContainer.addView(v)
            }
            Screen.RECAP -> {
                val v = inflater.inflate(R.layout.practice_screen_recap, screenContainer, false)
                bindRecap(v)
                screenContainer.addView(v)
                ShowhowService.onPracticeRecapShown(offerMode, relationWord)
            }
        }
        ShowhowService.refreshCurrentScreen()
    }

    private fun bindHome(root: View) {
        root.findViewById<View>(R.id.contact_ramesh).setOnClickListener { view ->
            hapticTap(view)
            showScreen(Screen.CHAT)
        }
        val wrongTapIds = listOf(
            R.id.btn_home_search,
            R.id.btn_home_profile,
            R.id.action_scan_qr,
            R.id.action_pay_anyone,
            R.id.action_bank_transfer,
            R.id.action_mobile_recharge,
            R.id.pill_tap_pay,
            R.id.pill_upi_lite,
            R.id.pill_rewards,
            R.id.contact_sunita,
            R.id.contact_kavita,
            R.id.contact_deepak,
            R.id.contact_mohan,
            R.id.contact_gupta,
            R.id.contact_raju,
            R.id.contact_more,
            R.id.bill_mobile,
            R.id.bill_dth,
            R.id.bill_electricity,
            R.id.bill_gas,
            R.id.btn_home_history,
            R.id.btn_home_balance,
            R.id.nav_practice_money,
            R.id.nav_practice_you,
        )
        for (id in wrongTapIds) {
            root.findViewById<View>(id)?.setOnClickListener { view ->
                hapticSoftWarn(view)
            }
        }
    }

    private fun bindChat(root: View) {
        root.findViewById<View>(R.id.btn_chat_back).setOnClickListener { view ->
            hapticTap(view)
            showScreen(Screen.HOME)
        }
        root.findViewById<View>(R.id.btn_chat_pay).setOnClickListener { view ->
            hapticTap(view)
            showScreen(Screen.AMOUNT)
        }
        root.findViewById<View>(R.id.btn_chat_message).setOnClickListener { view ->
            hapticSoftWarn(view)
        }
    }

    private fun bindAmount(root: View) {
        val display = root.findViewById<TextView>(R.id.practice_amount_display)
        val nextBtn = root.findViewById<ImageButton>(R.id.btn_amount_next)

        fun syncAmountUi() {
            val digits = amountBuffer.value
            val num = digits.toLongOrNull() ?: 0L
            display.text = if (digits.isEmpty()) "₹ 0" else "₹ $digits"
            display.contentDescription = "amount:$digits"
            nextBtn.isEnabled = num > 0L
            nextBtn.alpha = if (num > 0L) 1f else 0.4f
        }

        syncAmountUi()
        root.findViewById<View>(R.id.btn_amount_back).setOnClickListener { view ->
            hapticTap(view)
            showScreen(Screen.CHAT)
        }
        nextBtn.setOnClickListener { view ->
            val num = amountBuffer.value.toLongOrNull() ?: 0L
            if (num > 0L) {
                hapticTap(view)
                showScreen(Screen.CONFIRM)
            }
        }

        val digitButtons = mapOf(
            R.id.key_0 to '0',
            R.id.key_1 to '1',
            R.id.key_2 to '2',
            R.id.key_3 to '3',
            R.id.key_4 to '4',
            R.id.key_5 to '5',
            R.id.key_6 to '6',
            R.id.key_7 to '7',
            R.id.key_8 to '8',
            R.id.key_9 to '9',
        )
        for ((id, ch) in digitButtons) {
            root.findViewById<View>(id).setOnClickListener { view ->
                hapticKey(view)
                amountBuffer.appendDigit(ch, stripLeadingZero = true)
                syncAmountUi()
                ShowhowService.refreshCurrentScreen()
            }
        }
        root.findViewById<View>(R.id.key_back).setOnClickListener { view ->
            hapticKey(view)
            amountBuffer.backspace()
            syncAmountUi()
            ShowhowService.refreshCurrentScreen()
        }
    }

    private fun bindConfirm(root: View) {
        val amtText = amountBuffer.value.ifBlank { "10" }
        root.findViewById<TextView>(R.id.confirm_amount_text).text = "₹ $amtText"
        root.findViewById<TextView>(R.id.confirm_read_aloud_label).text =
            if (Prefs.currentLang == AppLang.EN) "Read aloud" else "ज़ोर से पढ़ें"
        val sendBtn = root.findViewById<Button>(R.id.btn_send)
        sendBtn.text = "Pay ₹$amtText"
        sendBtn.contentDescription = "Pay ₹$amtText"

        root.findViewById<View>(R.id.btn_confirm_back).setOnClickListener { view ->
            hapticTap(view)
            showScreen(Screen.AMOUNT)
        }
        sendBtn.setOnClickListener { view ->
            hapticTap(view)
            pinBuffer.clear()
            showScreen(Screen.PIN)
        }
    }

    private fun bindPin(root: View) {
        val amtText = amountBuffer.value.ifBlank { "10" }
        root.findViewById<TextView>(R.id.pin_sending_amount).text = "Sending: ₹$amtText"
        root.findViewById<TextView>(R.id.pin_practice_note).text = localizedPinNote()

        val dotsContainer = root.findViewById<LinearLayout>(R.id.practice_pin_dots)
        val dotViews = listOf(
            root.findViewById<View>(R.id.pin_dot_1),
            root.findViewById<View>(R.id.pin_dot_2),
            root.findViewById<View>(R.id.pin_dot_3),
            root.findViewById<View>(R.id.pin_dot_4),
        )

        fun syncDotsUi() {
            val count = pinBuffer.length
            dotsContainer.contentDescription = "pin:$count"
            dotViews.forEachIndexed { idx, dot ->
                dot.setBackgroundResource(
                    if (idx < count) R.drawable.bg_practice_pin_dot_filled
                    else R.drawable.bg_practice_pin_dot_empty,
                )
            }
        }

        fun handleWrongPinDigit(view: View) {
            hapticSoftWarn(view)
            pinBuffer.clear()
            syncDotsUi()
            ObjectAnimator.ofFloat(dotsContainer, "translationX", 0f, -18f, 18f, -12f, 12f, 0f).apply {
                duration = 340L
                start()
            }
            ShowhowService.onPracticePinWrong()
            ShowhowService.refreshCurrentScreen()
        }

        syncDotsUi()
        val digitButtons = mapOf(
            R.id.key_0 to '0',
            R.id.key_1 to '1',
            R.id.key_2 to '2',
            R.id.key_3 to '3',
            R.id.key_4 to '4',
            R.id.key_5 to '5',
            R.id.key_6 to '6',
            R.id.key_7 to '7',
            R.id.key_8 to '8',
            R.id.key_9 to '9',
        )
        for ((id, ch) in digitButtons) {
            root.findViewById<View>(id).setOnClickListener { view ->
                hapticKey(view)
                val next = pinBuffer.appendDigit(ch)
                if (!PracticeKeypadBuffer.PRACTICE_PIN.startsWith(next)) {
                    handleWrongPinDigit(view)
                } else {
                    syncDotsUi()
                    ShowhowService.refreshCurrentScreen()
                }
            }
        }
        root.findViewById<View>(R.id.key_back).setOnClickListener { view ->
            hapticKey(view)
            pinBuffer.backspace()
            syncDotsUi()
            ShowhowService.refreshCurrentScreen()
        }
        root.findViewById<View>(R.id.key_submit).setOnClickListener { view ->
            if (pinBuffer.value == PracticeKeypadBuffer.PRACTICE_PIN) {
                hapticConfirm(view)
                pinBuffer.clear()
                showScreen(Screen.SUCCESS)
            } else {
                handleWrongPinDigit(view)
            }
        }
    }

    private fun bindSuccess(root: View) {
        val amtText = amountBuffer.value.ifBlank { "10" }
        root.findViewById<TextView>(R.id.success_amount_text).text = "₹ $amtText.00"
        val primary = root.findViewById<Button>(R.id.btn_success_primary)
        val secondary = root.findViewById<Button>(R.id.btn_success_secondary)

        val en = Prefs.currentLang == AppLang.EN
        if (isSoloRun) {
            primary.text = if (en) "Spot a payment scam" else "हाँ, धोखा पहचानना सीखें"
            secondary.text = if (en) "Go to summary" else "सीधे सारांश देखें"
            primary.setOnClickListener { view ->
                hapticTap(view)
                showScreen(Screen.SCAM)
            }
            secondary.setOnClickListener { view ->
                hapticTap(view)
                showScreen(Screen.RECAP)
            }
        } else {
            primary.text = if (en) "Try once on my own (Solo)" else "हाँ, खुद करके देखूँगा"
            secondary.text = if (en) "Learn to spot a scam" else "नहीं, धोखा पहचानना सीखें"
            primary.setOnClickListener { view ->
                hapticTap(view)
                startSendLesson(solo = true)
            }
            secondary.setOnClickListener { view ->
                hapticTap(view)
                showScreen(Screen.SCAM)
            }
        }
    }

    private fun bindScam(root: View) {
        val card = root.findViewById<LinearLayout>(R.id.practice_scam_card)
        if (isScamTrappedUi) {
            card.setBackgroundResource(R.drawable.bg_practice_scam_trapped)
        } else {
            card.setBackgroundResource(R.drawable.bg_practice_card)
        }

        root.findViewById<Button>(R.id.btn_request_decline).setOnClickListener { view ->
            hapticConfirm(view)
            completeScamDecline()
        }
        root.findViewById<Button>(R.id.btn_request_trap).setOnClickListener { view ->
            hapticSoftWarn(view)
            triggerScamTrapUi(card)
        }
    }

    private fun triggerScamTrapUi(card: View?) {
        hadScamTrap = true
        isScamTrappedUi = true
        card?.setBackgroundResource(R.drawable.bg_practice_scam_trapped)
        ShowhowService.onPracticeScamTrapped()
    }

    private fun completeScamDecline() {
        val bucket = if (hadScamTrap) Prefs.LessonState.GUIDED else Prefs.LessonState.UNASSISTED
        Prefs.setPracticeState(this, "practice-scam-collect", bucket)
        ShowhowService.onPracticeScamDeclined()
        showScreen(Screen.SCAM_DECLINED)
    }

    private fun bindScamDeclined(root: View) {
        val btn = root.findViewById<Button>(R.id.btn_scam_continue)
        btn.text = if (Prefs.currentLang == AppLang.EN) "Continue" else "आगे बढ़ें"
        btn.setOnClickListener { view ->
            hapticTap(view)
            showScreen(Screen.RECAP)
        }
    }

    private fun bindRecap(root: View) {
        val en = Prefs.currentLang == AppLang.EN
        root.findViewById<TextView>(R.id.recap_title).text =
            if (en) "3 Rules to Remember" else "याद रखने वाली 3 बातें"
        root.findViewById<TextView>(R.id.recap_rule1_title).text =
            if (en) "1. Check the banking name" else "1. बैंकिंग नाम जाँचें"
        root.findViewById<TextView>(R.id.recap_rule1_desc).text =
            if (en) "Verify who you are paying before tapping Pay" else "भेजने से पहले नाम ध्यान से देखिए"
        root.findViewById<TextView>(R.id.recap_rule2_title).text =
            if (en) "2. Read the amount aloud" else "2. रकम बोलकर पढ़ें"
        root.findViewById<TextView>(R.id.recap_rule2_desc).text =
            if (en) "Say the number out loud to catch extra zeros" else "रकम ज़ोर से पढ़कर पक्का करें"
        root.findViewById<TextView>(R.id.recap_rule3_title).text =
            if (en) "3. PIN only sends money" else "3. PIN सिर्फ़ भेजने के लिए"
        root.findViewById<TextView>(R.id.recap_rule3_desc).text =
            if (en) "Never enter a PIN to receive money or prizes" else "पैसे पाने के लिए PIN कभी नहीं लगता"

        root.findViewById<TextView>(R.id.recap_handoff_text).text =
            PracticeCopy.recapHandoffBanner(offerMode, relationWord).textFor(Prefs.currentLang)

        val readyBtn = root.findViewById<Button>(R.id.btn_recap_ready)
        val againBtn = root.findViewById<Button>(R.id.btn_recap_again)
        readyBtn.text = if (en) "I'm Ready" else "मैं तैयार हूँ"
        againBtn.text = if (en) "Practice Once More" else "एक बार और अभ्यास"

        readyBtn.setOnClickListener { view ->
            hapticConfirm(view)
            finish()
        }
        againBtn.setOnClickListener { view ->
            hapticTap(view)
            startSendLesson(solo = false)
        }
    }

    // PracticeHost voice-driven transitions (called on main thread by ShowhowService)

    override fun onVoiceRestartLesson() {
        when (currentScreen) {
            Screen.SCAM, Screen.SCAM_DECLINED -> showScreen(Screen.SCAM)
            else -> startSendLesson(solo = false)
        }
    }

    override fun onVoiceStartSoloRun() {
        startSendLesson(solo = true)
    }

    override fun onVoiceStartScamDrill() {
        showScreen(Screen.SCAM)
    }

    override fun onVoiceDeclineScam() {
        if (currentScreen == Screen.SCAM) {
            completeScamDecline()
        }
    }

    override fun onVoiceFallForScamTrap() {
        if (currentScreen == Screen.SCAM) {
            val card = findViewById<View>(R.id.practice_scam_card)
            triggerScamTrapUi(card)
        }
    }

    override fun onVoiceOpenRecap() {
        showScreen(Screen.RECAP)
    }

    override fun onVoiceClosePractice() {
        finish()
    }

    private fun localizedPracticeBanner(): String =
        if (Prefs.currentLang == AppLang.EN) {
            "PRACTICE MODE · NO REAL MONEY"
        } else {
            "अभ्यास मोड · असली पैसे नहीं"
        }

    private fun localizedSoloBanner(): String =
        if (Prefs.currentLang == AppLang.EN) {
            "Solo Confidence Run · Ring Hidden (Voice safety net ready)"
        } else {
            "खुद करके देखें · घेरा बंद है (ज़रूरत पर मदद मिलेगी)"
        }

    private fun localizedPinNote(): String =
        if (Prefs.currentLang == AppLang.EN) {
            "1234 · Practice PIN — never enter your real UPI PIN here."
        } else {
            "1234 · अभ्यास PIN — अपना असली UPI PIN यहाँ कभी न डालें।"
        }

    private fun applyStripeBackground(target: View) {
        val sizePx = (24 * resources.displayMetrics.density).toInt().coerceAtLeast(16)
        val tile = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(tile)
        canvas.drawColor(Color.parseColor("#F4B63F"))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#EEAA2E")
            style = Paint.Style.FILL
        }
        val half = sizePx / 2f
        val full = sizePx.toFloat()
        val p1 = Path().apply { moveTo(0f, 0f); lineTo(half, 0f); lineTo(0f, half); close() }
        val p2 = Path().apply { moveTo(full, 0f); lineTo(full, half); lineTo(half, full); lineTo(0f, full); close() }
        canvas.drawPath(p1, paint)
        canvas.drawPath(p2, paint)
        target.background = BitmapDrawable(resources, tile).apply {
            setTileModeXY(Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }

    private fun hapticTap(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    private fun hapticKey(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun hapticSoftWarn(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            view.performHapticFeedback(HapticFeedbackConstants.REJECT)
        } else {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    private fun hapticConfirm(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        } else {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
    }

    companion object {
        private const val EXTRA_MODE = "practice_mode"
        private const val EXTRA_REL_HI = "practice_rel_hi"
        private const val EXTRA_REL_EN = "practice_rel_en"
        private const val MODE_DO_NOW = "do_now"
        private const val MODE_LEARN = "learn"

        @Volatile
        var isForeground: Boolean = false
            private set

        fun intent(
            context: Context,
            mode: PracticeOfferMode = PracticeOfferMode.LEARN,
            relationWord: RelationWord? = null,
        ): Intent = Intent(context, PracticePayActivity::class.java).apply {
            putExtra(EXTRA_MODE, if (mode == PracticeOfferMode.LEARN) MODE_LEARN else MODE_DO_NOW)
            if (relationWord != null) {
                putExtra(EXTRA_REL_HI, relationWord.hi)
                putExtra(EXTRA_REL_EN, relationWord.en)
            }
        }
    }
}

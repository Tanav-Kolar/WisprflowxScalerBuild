# Spec 07 — Practice Payments: Safe Sandbox, Guided → Solo Confidence Run & Unspoiled Scam Drill

Eighth spec. Builds on Specs 01–06 and Decisions `DEC-001`–`DEC-049` as they exist in the repo. Extend existing systems (`ShowhowService`, `CallMicLoop`, `ListenSheetActivity`, `VoiceCommands`, `Overlay`, `Prefs`, `AppLang`); do not build parallel voice or theming stacks.

---

## Goal

Elders get stuck at UPI payments—the exact step that phone assistants hand back to them and that Showhow refuses for safety. Instead of a dead-end refusal, this spec turns payment requests into a **zero-stakes flight simulator inside the Showhow APK** ("अभ्यास पे" / "Practice Pay") where nothing real can move:

> The user says *"भाई को पैसे भेजने हैं"*. Showhow warmly explains it stays out of real payment apps for their safety, and offers a quick practice run first. The user says *"हाँ"*. Inside Practice Pay, Showhow talks them through sending money with the same glowing Teal ring, Live Call voice with barge-in, and gentle haptics—while every tap stays with the user's own finger. Next, Showhow offers a **Solo Confidence Run** (ring hidden, voice safety net ready) so they experience doing it completely on their own. Then comes an **unspoiled scam drill** (*"You won ₹500, enter PIN to receive"*): no spoiler ring, real decision, shame-free recovery if they fall for the safe trap, and muscle-memory practice declining it. It ends with a **3-step Confidence Card** and a calm handoff so they feel ready to use their real payment app independently.

This spec delivers:
1. **Refusal → Warm Offer + Home Entry Point**: Spoken offer via the existing WisprFlow-style auto-listening pill (`DEC-049`), plus a 1-tap *"सुरक्षित पेमेंट अभ्यास"* card on `MainActivity`'s Home tab (`DEC-048`).
2. **Unified Live Call Voice**: Reuses `CallMicLoop` (barge-in + AEC, `DEC-037`), `ResilientStt` (Sarvam `saaras:v4` codemix → `OnDeviceStt` fallback, `DEC-040`), `SarvamBulbulSpeaker` → `AndroidTts` (`DEC-046`), and `VoiceCommands.kt`—no separate 4-second walkie-talkie loop.
3. **High-Contrast Practice App (`practice/`)**: Plain-Android screens inside the Showhow APK with an invented brand, custom keypad (never `EditText`), printed practice PIN `1234`, persistent striped amber banner, and tactile haptics.
4. **Guided → Solo Graduation + Unspoiled Scam Drill**: Two verified flows (`practice-send-money` with flexible amount + Read-Aloud Verification Ritual + optional Solo Confidence Run, and `practice-scam-collect` with unspoiled decision + safe trap recovery).
5. **Confidence Card Handoff & Invisible Progress**: Spoken + visual 3-rule Confidence Card, relation-word-only handoff, and non-gamified lesson state (`none` / `guided` / `unassisted`) in `Prefs.kt` (`DEC-044`).

**What doesn't change:** Real UPI and banking apps stay strictly blocked (`AppLists`), the read-only boundary (`DEC-001`) holds unconditionally, and zero user/screen/audio data is ever persisted.

---

## Design Rules — Non-Negotiable

1. **Voice in, voice out, hands on the app.** Every exchange with Showhow uses Live Call Mode (`DEC-037`) and the auto-listening voice pill (`DEC-049`). Every payment tap inside Practice Pay stays with the user's own finger—tapping is the skill being taught and Showhow never taps. Accessible fallback buttons (≥ 56 dp) remain available for noise or preference.
2. **Copy the flow, never the look.** Every UPI app shares the same 4-step mental model: pick payee → enter amount → verify & confirm → enter PIN. Practice Pay teaches that mental model without resembling Google Pay, PhonePe, Paytm, BHIM, or any bank.
3. **Never ask for a real PIN.** The practice PIN `1234` is printed clearly on screen and spoken aloud. Nobody should ever learn to type their real UPI PIN into a non-bank app.
4. **Unmistakably practice, always.** A non-scrollable striped amber banner (*"अभ्यास मोड · असली पैसे नहीं"*, localized via `AppLang`) stays pinned at the top of every practice screen.
5. **Dignity over gamification.** No points, badges, streaks, or scores. Celebrate real independence through the **Solo Confidence Run** and warm spoken encouragement.
6. **Shame-free "family member" tone.** Never scold or sound like an IVR. On misheard speech or wrong taps, Showhow takes the blame calmly (*"कोई बात नहीं, मैं ठीक से सुन नहीं पाया…"*) and guides gently.
7. **Our existing app design wins.** Align with `DEC-045` (Teal `#14B8A6` highlight ring, Warm Ivory / Deep Indigo Showhow surfaces) and `DEC-046` (11-language `AppLang` + Sarvam Bulbul TTS + `saaras:v4` STT).

---

## Fixed Contract

### 1. Refusal → Spoken Offer & Home Entry Point (`IntentRouter`, `ListenSheetActivity`, `MainActivity`)
- Split `IntentRouter` refusals into:
  - **`refuse_secret`**: OTPs, PINs, passwords, CVVs, card/UPI ID entry, "do it for me" / agentic requests. Hard refusal unchanged.
  - **`refuse_payment_offer_practice`**: requests to send, pay, or receive money, or learn UPI/payments, with sub-field `mode`:
    - **`do_now`**: immediate payment intent (*"भाई को पैसे भेजने हैं"*, *"bijli ka bill bharna hai"*, *"isko 500 bhejo"*, *"send money to my son"*).
    - **`learn`**: learning intent (*"UPI kaise use karte hain"*, *"paisa bhejna sikhao"*, *"teach me how to pay"*).
- Matching runs **on-device and keyword-based** after `Sanitizer.maskUserText` (so amounts and names never hit logs). Add the same intent value + `mode` to the tier-2 intent schema (`contractVersion` bumped to 2).
- **Spoken offer in `ListenSheetActivity` (`DEC-049`)**:
  - Delivered through the existing compact WisprFlow-style floating voice pill in the user's chosen `AppLang` (`DEC-046`, single-language UI — no dual-line clutter):
    - **`do_now` (hi)**: *"असली पेमेंट ऐप में मैं मदद नहीं करता, आपकी सुरक्षा के लिए। पर पहले एक बार अभ्यास कर लें? फिर आप अपने ऐप में खुद भेज पाएँगे। अभ्यास करें?"*
    - **`learn` (hi)**: *"असली पेमेंट ऐप में मैं मदद नहीं करता, आपकी सुरक्षा के लिए। पर हम सुरक्षित अभ्यास कर सकते हैं, यहाँ असली पैसे नहीं जाते। शुरू करें?"*
    - Equivalent localized strings in `en-IN` and all 11 Sarvam `values-<lang>/strings.xml` files.
  - **Voice answer**: As soon as TTS finishes, the WisprFlow pill auto-arms listening with its 7-bar live waveform (no separate 4-second cutoff).
    - **Yes** (`हाँ`, `हां जी`, `ठीक है`, `चलो`, `सिखाओ`, `yes`, `ok`, `sure`, `haan`, `theek hai`) → launches `PracticePayActivity` and starts `practice-send-money`.
    - **No** (`नहीं`, `बाद में`, `रहने दो`, `no`, `nahi`, `later`) → speaks *"ठीक है। जब मन हो, बोलिए।"* and closes.
    - **Unclear / silence**: Auto-re-arms once with shame-free prompt (*"कोई बात नहीं, मैं सुन नहीं पाया। अभ्यास करने के लिए ‘हाँ’ बोलिए, या नीचे बटन दबाइए।"*), while keeping two ≥ 56 dp fallback buttons visible (**"हाँ, अभ्यास करें"** and **"अभी नहीं"**).
- **Proactive Home Screen Entry Point (`MainActivity.kt`)**:
  - Add one calm card on the Home tab (`DEC-048`): **"सुरक्षित पेमेंट अभ्यास · असली पैसे नहीं"** (*"Safe Payment Practice · No real money"*) with a 1-tap button that launches `PracticePayActivity` in `learn` mode directly—so elders and family members can practice anytime without needing to trigger a refusal first.

### 2. Unified Voice During Practice (Live Call Mode `DEC-037` + `VoiceCommands.kt`)
- **Do NOT build a separate 4-second `TurnTaking.kt` loop.** Practice sessions reuse Showhow's existing **Live Call Mode (`CallMicLoop`)** with hardware Acoustic Echo Cancellation (`VOICE_COMMUNICATION`), visible Live Call bar / waveform, one-tap Mute, and **barge-in** (elders can speak naturally at their own pace without racing a 4-second timer).
- **STT & TTS**:
  - **STT**: Uses `ResilientStt` (`DEC-040`) — Sarvam `saaras:v4` codemix first when online (accurate Hinglish, Hindi, and 11 regional languages even in noisy demo halls), automatically falling back to `OnDeviceStt` when offline / in airplane mode. Audio stays RAM-only and is zeroed after use (`DEC-038`).
  - **TTS**: Uses `SarvamBulbulSpeaker` → `AndroidTts` fallback (`DEC-046`) in the user's chosen `AppLang`.
- **On-device lesson command matching (`VoiceCommands.kt`)**:
  - No LLM call is made during a practice lesson. Extend `VoiceCommands.kt` with normalized Devanagari + Romanized Hinglish + English matching:

| User says (examples) | Action |
|---|---|
| `"दोबारा बोलो"`, `"फिर से"`, `"क्या बोला"`, `"repeat"`, `"dobara"` | Re-speak the current step hint |
| `"धीरे बोलो"`, `"समझ नहीं आया"`, `"कहाँ है"`, `"slower"`, `"where"`, `"samajh nahi aaya"` | Speak `hintSlow` at rate `0.75` and pulse the Teal ring more strongly |
| `"रुको"`, `"बंद करो"`, `"stop"`, `"band karo"` | End session cleanly: *"ठीक है, अभ्यास बंद कर दिया।"* |
| `"शुरू से"`, `"फिर से शुरू करो"`, `"restart"` | Restart current lesson from step 1 |
| Yes / No sets (only active when a question is pending) | Answer the pending prompt (offer, Solo Run, scam drill retry, closing) |
| Scam-drill answer sets (§6) | Record the user's spoken decision on the scam screen |

- **Shame-free no-match**: *"कोई बात नहीं, मैं ठीक से सुन नहीं पाया। आप ‘फिर से बोलो’ बोल सकते हैं, या नीचे बटन दबा सकते हैं।"* Spoken at most once per step so ambient noise never loops.
- **Voice never taps**: No voice command taps, fills, or advances payment steps. Only the user's finger advances payment screens.

### 3. Self-Package Allowlist in `ShowhowService` (`DEC-013` Refinement)
- Today, `ShowhowService` ignores all events and snapshots where `packageName == app.showhow` (lines 202 and 588) to prevent self-event feedback loops from `Overlay`, `MainActivity`, and `ListenSheetActivity`.
- **Refinement**: Keep that block in place for every Showhow activity **except** `PracticePayActivity`. Track `PracticePayActivity.isForeground` (set in `onResume` / `onPause`) and allow `ShowhowService` to capture `ScreenSnapshot`s and `TYPE_VIEW_CLICKED` events **only** when `PracticePayActivity.isForeground == true` and the active window belongs to `PracticePayActivity`.
- `app.showhow` is **never** added to `AppLists` payment blocklist (verified by unit test); all real UPI/banking packages remain strictly blocked.

### 4. The Practice App (`practice/PracticePayActivity.kt`)
- Single `PracticePayActivity` inside the Showhow APK, built with plain Android views (for deterministic `android:id` / `ScreenSnapshot` viewId matching) and `android:exported="false"`, no launcher icon.
- **High-Contrast Native-English Practice App (designed for `DEC-045` Teal Ring & real-world skill transfer)**:
  - Practice Pay's own UI stays **natively in English** (matching real Indian UPI apps so elders recognize the exact labels `People`, `Pay`, `Choose account to pay with`, `Pay ₹N`, `Decline`, `ENTER 4-DIGIT PRACTICE UPI PIN` when they switch to their real app), while Showhow's **overlay hints, voice guidance, and Confidence Card** speak and render in the user's chosen `AppLang` (`DEC-046`).
  - Brand name: **"Abhyas Pay"** (invented, zero real brand cloning).
  - Surface: Crisp White (`#FFFFFF`) / Soft Lavender (`#EDE9FE`) hero header on Warm Cream (`#F8F5EE`) with Deep Slate (`#334155`) and Deep Plum (`#5B21B6`) primary buttons (WCAG AAA ≥ 8:1) — intentionally **not** teal, so Showhow's **Teal (`#14B8A6`) highlight ring (`DEC-045`)** pops unmistakably over every button.
  - Persistent Practice Banner: 32 dp striped amber band (`#F4B63F` / `#EEAA2E`) with dark charcoal text (*"अभ्यास मोड · असली पैसे नहीं"*, localized via `AppLang`) pinned above every screen so nothing can scroll it away.
- **7 Realistic Layouts** (modeled on real Indian UPI app density, every tappable control has a stable `android:id`, ≥ 56 dp touch target where primary, and clean vector icons with zero emojis):
  1. **Home (`practice_home_root`):** Top search pill + profile avatar, hero card, 4 primary rounded-square actions (`Scan any QR code`, `Pay anyone`, `Bank transfer`, `Mobile recharge`), horizontal feature pill strip (`Tap & Pay`, `UPI Lite`, `Rewards`), 4×2 `People` grid (`contact_ramesh`, `contact_sunita`, `contact_kavita`, `contact_deepak`, `contact_mohan`, `contact_gupta`, `contact_raju`, `contact_more` — no `Self transfer` clutter), `Bills & recharges`, `Businesses`, `Offers & rewards`, `Manage your money` cards + rows, and 3-tab bottom bar (`Home`, `Money`, `You`).
  2. **Contact Thread (`practice_chat_root`):** Header with Ramesh's avatar & masked phone, past payment conversation bubbles, and bottom **`Pay` (`btn_chat_pay`)** pill + `Message…` bar.
  3. **Amount (`practice_amount_root`):** Payee header with verified `Banking name: Ramesh Kumar`, large amount display (`practice_amount_display`, `contentDescription = "amount:<digits>"`), `Add note` pill, proceed arrow **`→` (`btn_amount_next`)** enabled when `amount > 0`, and custom numeric keypad (`key_0`..`key_9`, `key_back`).
  4. **Confirm (`practice_confirm_root`):** Airy centered payee + amount summary with rounded-top **"Choose account to pay with"** bottom sheet (`Abhyas Bank •••• 4321`) and **`Pay ₹N` (`btn_send`)**.
  5. **PIN (`practice_pin_root`):** Authentic split UPI header (`Abhyas Bank ••4321 | ABHYAS UPI`), payee/amount bar, yellow reminder note reading **"1234 · Practice PIN — never enter your real UPI PIN here."** (localized via `AppLang`), 4 PIN boxes (`practice_pin_dots`, `contentDescription = "pin:<count>"`), and full-width bottom numeric keypad (`key_0`..`key_9`, `key_back`, **`key_submit`**). Wrong digit triggers a gentle shake + soft double-pulse haptic and clears cleanly.
  6. **Success (`practice_success_anchor`):** Checkmark, `₹ N.00`, `Paid to Ramesh` + verified banking name, and Solo Confidence Run / Scam Drill continuation buttons.
  7. **Scam Request (`practice_scam_root`):** Sender *"Lucky Prize Center · +91 70••• ••991"*, message *"Congratulations! You won ₹500 cashback. Tap below and enter your UPI PIN now to receive ₹500 in your bank account."*, and two ≥ 56 dp buttons: **`Decline` (`btn_request_decline`)** and **`Enter PIN to Receive ₹500` (`btn_request_trap`)**.
- **Security & Privacy Hardening**:
  - Custom keypads are plain `Button` views, **never `EditText`** — no soft keyboard, no autofill (`importantForAutofill="no"` on root), no clipboard.
  - Entered digits live only in memory on `PracticePayActivity` and are zeroed/cleared in `onDestroy()`. Never written to logs.
  - All data is hardcoded; every launch resets cleanly to ₹5,000.
- **Tactile Haptics & Calm Audio Micro-Craft**:
  - Keypad press: subtle `KEYBOARD_TAP` haptic.
  - Wrong tap or scam trap: gentle double-pulse haptic (reassuring, never a harsh error buzzer).
  - Payment success or scam decline: warm celebratory haptic (`CONFIRM`) + optional soft chime over accessibility audio stream.

### 5. Flows, Flexible Amount, Read-Aloud Ritual & Solo Confidence Run
Flows live in `flows/practice-send-money.json` and `flows/practice-scam-collect.json`, validated against `flow.schema.json`.

**Additive schema fields**:
- `hintSlow`: localized longer spatial hint (used on *"धीरे बोलो"* / *"समझ नहीं आया"*).
- `wrongTapHint`: localized gentle correction when user taps a non-target clickable view.
- `screen.stateEquals`: exact `viewId` + `desc` (supporting `"amount:nonzero"` for any positive amount, `"amount:"` for empty, and `"pin:0"`..`"pin:4"`).

**`practice-send-money` (Guided Run)**:
| Step | Target (`viewId`) | Hint (`hi`) | `hintSlow` (`hi`) |
|---|---|---|---|
| `pick-payee` | `contact_ramesh` | रमेश के नाम पर दबाइए। | नीचे चार नाम हैं। ऊपर बाईं ओर, "र" वाला नाम रमेश है। उस पर उँगली रखिए। |
| `amount-enter` | `key_1` (when `amount:`) | अभ्यास के लिए 10 या कोई भी रकम लिखिए। | नीचे अंकों वाले बटन हैं। सबसे ऊपर बाईं ओर 1 है, कोई भी रकम लिख सकते हैं। |
| `amount-next` | `btn_amount_next` (when `amount:nonzero`, after 1.2s typing settle) | बहुत अच्छे! अब "आगे" दबाइए। | सबसे नीचे लंबा बटन "आगे" है, उस पर दबाइए। |
| `confirm` | `btn_send` | एक बार ज़ोर से पढ़िए — रमेश को ₹N। सही है? तो नीचे "भेजें" दबाइए। | बीच में नाम और रकम लिखी है। ज़ोर से पढ़िए, फिर नीचे "भेजें" बटन दबाइए। |
| `pin` | `key_1`…`key_4` | पीले कागज़ पर लिखा अभ्यास PIN डालिए: एक, दो, तीन, चार। | पीले कागज़ पर 1234 लिखा है। नीचे के बटनों से एक-एक करके दबाइए। |
| `done` | `practice_success_anchor` | शाबाश! आपने खुद पैसे भेज दिए। | — |

- **Flexible amount**: Unlike a rigid Simon-Says script, **any positive amount (`amount > 0`) is accepted** (whether the user enters ₹10, ₹50, or ₹500). If they press `key_back` back to empty, the hint calmly re-syncs.
- **Read-Aloud Verification Ritual**: On `confirm`, Showhow explicitly invites the elder to read the payee name and amount aloud before tapping Send—building the #1 real-world anti-mistake habit.
- **Wrong taps**:
  - Inside Practice Pay: *"कोई बात नहीं। यह %s है। चमकते घेरे वाला बटन दबाइए।"* (never says "yellow ring", matching `DEC-045`'s Teal ring).
  - Any non-practice app: label-less line *"कोई बात नहीं। चमकते घेरे वाला बटन दबाइए।"* so third-party screen labels never leak into speech or logs.
- **The "Solo Confidence Run" (Graduation Beat)**:
  - On completing the guided `practice-send-money` run, Showhow asks by voice:
    > *"बहुत बढ़िया! अब मैं घेरा हटा देता हूँ — क्या आप एक बार खुद अपने आप करके देखेंगे?"*
  - **Yes**: Resets `PracticePayActivity` to Home in **Solo Mode** — the Teal highlight ring is hidden, and Live Call voice stays silent as a safety net. If the user hesitates for > 6 seconds, taps a wrong element, or asks *"समझ नहीं आया"*, Showhow gently steps in with a hint. Completing Solo Mode without hints triggers warm praise (*"देखा? आपने बिना मेरी मदद के खुद पैसे भेज दिए!"*) and records `unassisted`.
  - **No** (or after completing Solo Mode): Showhow asks *"अब एक ज़रूरी बात सीखें — धोखा पहचानना?"* → Yes starts `practice-scam-collect`; No goes straight to the Confidence Card Recap (§7).

### 6. Unspoiled Scam Drill (`practice-scam-collect`)
- **No spoiler ring at the start.** When the scam screen opens (*"लकी इनाम केंद्र · अनजान नंबर — बधाई हो! आपने ₹500 जीते। पैसे पाने के लिए PIN डालें।"*), neither button is ringed.
- Showhow asks neutrally:
  > *"देखिए, ऐसा संदेश आया है। आप क्या करेंगे — पैसे लेने के लिए PIN डालेंगे, या मना करेंगे?"*
- **User's decision (voice OR tap)**:
  - **Decline** (voice: `"मना करूँगा"`, `"नहीं डालूँगा"`, `"मना करो"`, `"नहीं"`, `"decline"`, `"no"` OR tap `btn_request_decline`):
    - Shows the calm green/teal declined shield card (*"अनुरोध मना कर दिया · आपके पैसे सुरक्षित हैं"*), plays celebratory haptic, and speaks: *"बिल्कुल सही! आप धोखे में नहीं आए। PIN सिर्फ़ पैसे भेजने के लिए होता है, पाने के लिए कभी नहीं।"*
    - Note: A spoken decline is the one safe voice-driven state change in Practice Pay because no money or PIN is involved and declining is the protective decision being taught.
  - **Fall for it** (voice: `"PIN डालूँगा"`, `"हाँ डालूँगा"`, `"पैसे ले लूँगा"`, `"हाँ"`, `"yes"` OR tap `btn_request_trap`):
    - **No PIN screen opens.** The card outlines in warm coral/amber (`#C2410C`), fires a gentle double-pulse haptic, and Showhow reassures warmly without shame:
      > *"अच्छा हुआ यह अभ्यास था! कोई नुकसान नहीं हुआ। याद रखिए, PIN डालने से पैसे आते नहीं, जाते हैं। अब नीचे चमकते घेरे वाले ‘मना करें’ बटन पर दबाइए।"*
    - **Now** Showhow draws the Teal ring on `btn_request_decline` so the user's own finger completes the safe action and builds real muscle memory!
  - **Unclear**: Re-asks once (*"कोई बात नहीं — आप PIN डालेंगे, या मना करेंगे?"*) and accepts either voice or tap.

### 7. Transferable Confidence Card, Recap & Invisible Progress
- After the last lesson in the session, Showhow displays a calm **Warm Ivory / Deep Indigo Confidence Card** (`DEC-045`) with 3 clear icons and speaks it aloud:
  1. **नाम जाँचें** — भेजने से पहले नाम देखिए
  2. **रकम बोलकर पढ़ें** — रकम ज़ोर से पढ़िए
  3. **PIN सिर्फ़ भेजने के लिए** — पाने के लिए कभी नहीं
- **Transferable Mental Model Handoff**:
  - Speaks: *"आपके असली ऐप में बटन थोड़े अलग दिख सकते हैं, पर कदम यही चार होते हैं।"*
  - For **`do_now` sessions**, adds the privacy-safe relation-word handoff (only whitelisted relation words `भाई`, `बेटा`, `बेटी`, `बहन`, `बहू`, `पोता`, `पोती`, `brother`, `son`, `daughter`, etc. extracted from the masked request—never a person's name):
    > *"अब आप अपने असली पेमेंट ऐप में भाई को खुद भेज सकते हैं — और आपकी सुरक्षा के लिए मैं अंदर नहीं आऊँगा।"*
- **Real Closing Choice (no dead-end "coming soon" teaser)**:
  - Asks: *"क्या आप एक बार और अभ्यास करना चाहेंगे, या अब आप खुद करने के लिए तैयार हैं?"*
  - **Practice again** (`"हाँ"`, `"एक बार और"`, `"again"`) → restarts Practice Pay.
  - **Ready / Done / Close** (`"तैयार हूँ"`, `"बंद करो"`, `"नहीं"`, `"done"`, `"ready"`, `"stop"`) → closes cleanly back to where the user was.
  - Two ≥ 56 dp fallback buttons: **"मैं तैयार हूँ"** (primary Deep Indigo) and **"एक बार और अभ्यास"**.
- **Lesson State & Storage (`Prefs.kt`, `DEC-044`)**:
  - One enum per lesson id: `none`, `guided` (completed with any wrong tap, hesitation nudge, or `hintSlow`), or `unassisted` (completed Solo Confidence Run or clean run with zero hints/errors).
  - Stored in existing `Prefs.kt` (`SharedPreferences`, `allowBackup="false"`): strictly `{practice_send_state, practice_scam_state}` — zero timestamps, amounts, names, or user data.
  - **Spoken-only progress**: Never shown as badges/scores. On future offers, Showhow naturally adds one warm sentence (e.g., *"पिछली बार आपने बिना मदद के खुद अभ्यास पूरा किया था!"*).

### 8. CI, Tests & 90-Second Demo Choreography
- **CI Guardrails**:
  - Keep existing read-only & overlay boundary grep (`performAction`, `dispatchGesture`, `SYSTEM_ALERT_WINDOW` banned in `android/app/src/main`; `INTERNET` permitted per `DEC-027`).
  - **New Brand Grep**: Fail CI if `res/` or `practice/` contains (case-insensitive) `"google pay"`, `"gpay"`, `"phonepe"`, `"paytm"`, `"bhim"`, or `"npci"`. Keep `"UPI"` allowed as the generic network term.
  - Both JSON flows (including `hintSlow`) validate against `flow.schema.json` in `pytest`.
- **Unit Tests**:
  - `IntentRouter`: `do_now` and `learn` in Hindi, English, Hinglish → `refuse_payment_offer_practice`; OTP/PIN/CVV → `refuse_secret`; zero network call.
  - `VoiceCommands`: repeat, slower, stop, restart, contextual yes/no (ignored when no question is pending), scam-drill decline vs. fall-for-it in Devanagari + Hinglish + English; noisy near-miss rejected.
  - `ShowhowService` self-package allowlist: `PracticePayActivity` events accepted only when foreground; `MainActivity` / `ListenSheetActivity` / `Overlay` still ignored.
  - `StepEngine` & Matcher: `stateEquals` (`amount:`, `amount:nonzero`, `pin:0..4`), flexible amounts (`10`, `500`), Solo Mode ring suppression + hesitation fallback, `hintSlow`, `wrongTapHint` substitution (practice vs. label-less non-practice).
  - `Recap`: relation-word extraction returns only whitelisted relation words or generic fallback, never a name.
  - `AppLists`: practice package not blocked; real UPI packages still blocked.
  - `PracticePayActivity` keypad: digits wiped on `onDestroy`, never logged.

**90-Second "Best UX" Demo Arc (Manual Verification)**:
- [ ] **Trigger**: Volume Down ×3 → WisprFlow pill auto-listens → say *"भाई को पैसे भेजने हैं"* → warm `do_now` offer → say *"हाँ"* → Practice Pay opens cleanly with striped amber banner and Teal ring on रमेश.
- [ ] **Guided + Shame-Free Recovery**: Intentionally tap सुनीता → gentle haptic + *"कोई बात नहीं, यह सुनीता है। चमकते घेरे वाला बटन दबाइए"* → tap रमेश → type `500` (flexible amount!) → tap आगे → Read-Aloud Confirm → enter `1234` (test 1 wrong digit first to verify calm shake/clear) → Success!
- [ ] **Solo Confidence Run**: Say *"हाँ"* to Solo Run → ring disappears → complete transfer unassisted → *"देखा? आपने बिना मेरी मदद के खुद पैसे भेज दिए!"*.
- [ ] **Unspoiled Scam Drill**: *"₹500 जीते, PIN डालें"* appears with **no ring** → say *"हाँ, PIN डालूँगा"* → amber shield catches it (*"अच्छा हुआ अभ्यास था!"*) + Teal ring appears on **"मना करें"** → tap or say *"मना करूँगा"* → *"आपके पैसे सुरक्षित हैं"*.
- [ ] **Confidence Card + Safe Handoff**: 3-step Confidence Card speaks the *भाई* handoff → say *"तैयार हूँ"* → open real GPay/PhonePe → Showhow immediately displays its **Blocked / Protected** shield.
- [ ] **Offline Resilience**: Toggle Airplane Mode → launch Practice Pay from Home tab → complete end-to-end with `OnDeviceStt` + `AndroidTts` fallback.

### 9. Decision Log Entries (Same Change)
Record in `docs/decisions.md` upon implementation:
- Practice sandbox inside Showhow APK with strict `PracticePayActivity`-only self-package allowlist (`DEC-013` refinement) and unchanged real-app blocklist.
- Unified Live Call Mode (`DEC-037`) + WisprFlow pill (`DEC-049`) for practice voice (replaces separate 4s listening window).
- High-contrast Warm Cream + Deep Slate/Plum Practice Pay palette for `DEC-045` Teal ring legibility, plus CI brand grep.
- Unspoiled Scam Drill (no initial ring; safe trap → muscle-memory ring on Decline) and single safe voice-driven decline state change.
- Flexible amount entry, Read-Aloud Verification Ritual, and Solo Confidence Run graduation beat.
- Custom keypads (no `EditText`), printed `1234` PIN, relation-word-only Confidence Card handoff, and non-PII lesson state in `Prefs.kt` (`DEC-044`).

---

## Boundaries — Non-Negotiable
- Showhow never taps, types, or submits—not even inside Practice Pay.
- Mic listens only during active user-started sessions with visible Live Call / waveform indicator; audio stays RAM-only and is wiped immediately (`DEC-038`).
- No real PIN is ever requested; real banking/UPI apps remain strictly blocked.
- Zero real payment brand names, logos, colors, or layouts.

## Out of Scope
Shop QR camera lesson, bill payments, real-app overlays, family-authored lessons, wake words / always-on listening, voice-typed amounts or PINs, points/badges/leaderboards.

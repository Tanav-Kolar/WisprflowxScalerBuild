# Spec 06 — Minimal onboarding: language, then permissions

Seventh spec. Build it **after Spec 04**, so the permission list is final. It touches the main screen, a new setup activity, and the language used by hints and voice. Extend existing code; do not rewrite it. Build only what is described here.

## Goal

A first-time user, or the family member setting up the phone, goes from install to ready in **under 60 seconds and about 8 taps**:
1. Choose a language.
2. Approve permissions on one screen.
3. See "ready".

It must look effortless on camera: the finals demo films this flow for the judges.

## Fixed contract — be exact, do not substitute

### 1. When onboarding shows
- **No "onboarding done" flag is stored.** Readiness is worked out from live state each time the app opens:
  - **ready** = the service is connected (`ShowhowService.isConnected`, DEC-006) **and** the microphone permission is granted
  - if not ready, launching the app opens `SetupActivity` instead of the main screen
- **Side effect, wanted:** if an OEM battery manager kills the service later, opening the app leads straight back to the permission screen, with the missing item highlighted.
- The main screen also gets a "Setup / सेटअप" button to re-run it at any time.

### 2. Screen 1: Language
- Title: **"अपनी भाषा चुनिए / Choose your language"**.
- Two large buttons (min height 96 dp, full width, high contrast): **हिंदी** and **English**. No other content, and nothing to scroll.
- One tap selects the language and moves to screen 2. No separate confirm button.
- **Persistence without app storage:**
  - Android 13 and later: set the per-app language with the framework `LocaleManager`. The system keeps it, so the app still stores zero bytes (DEC-011).
  - Below Android 13: keep it in memory only, and default to the device language on the next launch.
  - Read the current language with `LocaleManager` on Android 13+, otherwise from the device language.
  - **No AppCompat dependency.** `NEEDS CLARIFICATION` if this proves impossible on API 26–32; record it in the challenges log rather than adding storage.
- **What the language changes** (one `Lang` value, read from the locale):
  - **Hint card (Spec 01 overlay):** the chosen language's line is shown large. The other line is hidden. Today both are shown, so this is a change.
  - **Spoken hints (Spec 04):** spoken in the chosen language.
  - **Speech recognition (Spec 04):** language hint `hi` or `en`. Mixed speech must still work either way.
  - **App screens:** add `values-hi/strings.xml` and `values/strings.xml` (English) for the setup screens, the main screen, the sheet and the Sends screen. Existing two-language strings in the sheet are split into the two files.
  - **Flow titles in the sheet:** the chosen language only.

### 3. Screen 2: Permissions (one screen, live)
- Title: **"दो अनुमतियाँ, फिर तैयार / Two permissions, then you're ready"**.
- **Two cards**, each with an icon, a one-line title, one plain line saying why, a status (✓ green "चालू / On", or "अभी बंद / Off"), and one large button:
  1. **Screen guidance.** Title "स्क्रीन पर रास्ता दिखाने के लिए / To point the way on screen". Why line: "Showhow सिर्फ़ देखता है कि कहाँ दबाना है। वह खुद कभी नहीं दबाता। / Showhow only sees where to tap. It never taps for you." (The product name comes from the single source.)
     - The button opens our service's page in Accessibility settings directly if the platform supports it (`ACTION_ACCESSIBILITY_DETAILS_SETTINGS` with our component, where available; `NEEDS CLARIFICATION`: confirm the API level). Otherwise it opens the general Accessibility settings.
     - Under the button, one line: "दोनों बटन चालू कीजिए / Turn on both switches", because the service and the shortcut both need to be on (DEC-011).
  2. **Microphone.** Title "आपकी बात सुनने के लिए / To hear what you say". Why line: "सिर्फ़ जब आप माइक दबाएँ। / Only when you press the mic." The button triggers the system permission dialog. If the permission is permanently denied, it opens App settings instead (DEC-008).
- **This supersedes CHG-007's "ask on first mic tap".** The mic is now requested here, with its reason shown on screen. The ask-on-tap path stays as a fallback for anyone who skipped it. Record this as a DEC entry.
- **Live status:** both cards re-check in `onResume`, and when service connection state changes. When both are on, the screen moves to screen 3 automatically after 600 ms. Nothing else to tap.
- **Help shown only when it's needed:** if the user returns from Accessibility settings, the service is still off, and the device is on Android 13+, show one expandable card under the first card: **"बटन धूसर (grey) है? / Is the switch greyed out?"** When expanded, it shows three short numbered steps (App info → ⋮ → Allow restricted settings) and a button that opens our App info page. Never show it before that.
- A small text link at the bottom: **"Showhow क्या भेजता है / What Showhow sends"** → the Spec 02 screen.
- Back returns to the language screen.

### 4. Screen 3: Ready
- A big ✓, and **"तैयार! / Ready!"**
- The two ways to call Showhow, each with a simple drawing:
  - "आवाज़ कम करने वाला बटन तीन बार दबाइए / Press volume-down three times"
  - "या स्क्रीन पर यह बटन दबाइए / Or tap this button on screen", with the accessibility-button icon
- **Live "try it":** while this screen is open, opening the sheet by either method shows a ✓ "बहुत अच्छे! / Well done!" toast, and the sheet opens as normal. It's optional, but good on camera.
- One button: **"शुरू करें / Start"** → the main screen.
- If Hindi voice data is missing and the language is Hindi, show one line with a button to the system TTS settings. This isn't a blocker.

### 5. Look and feel
- Same high-contrast yellow and black as the overlay. Body text at least 20 sp, buttons at least 64 dp tall, one primary action per screen.
- No scrolling on a 6.1-inch phone in either language at default font size. It may scroll at the largest font size.
- Every screen has TalkBack labels, and the status changes are announced.

### 6. Decision log
New entries:
- readiness worked out from live state, so no onboarding flag is stored
- language kept by the system `LocaleManager`, still zero bytes stored by the app
- mic requested during onboarding, superseding CHG-007, with the ask-on-tap fallback kept
- one-language hint cards
- restricted-settings help shown only after a failed attempt

## Boundaries — non-negotiable
- Two content screens plus Ready. No account, no sign-in, no tutorials, no carousels, no name entry.
- The app still writes nothing to disk.
- Onboarding never toggles a setting for the user. It only opens the right system page.

## Out of scope
Notification permission, battery-optimisation exemption prompts, a first-lesson walkthrough, family or helper accounts, language choices beyond Hindi and English.

If something here is ambiguous, write `NEEDS CLARIFICATION:` in a comment and continue, rather than inventing scope.

## Verify before you finish
1. Unit tests:
   - the readiness logic (four combinations of service and mic state)
   - which hint line shows for each `Lang`
   - every string key exists in both `values/` and `values-hi/`
2. A JVM or instrumented check that no `SharedPreferences`, `DataStore` or file write was added (extend the CI boundary grep to cover `getSharedPreferences`, `DataStore` and `openFileOutput`).

Manual checks on the phone (the human runs these, and they double as the demo rehearsal):
- [ ] Uninstall, then a fresh `adb install` of the debug APK: tap through and **time it**. Target under 60 s and about 8 taps. Record the actual numbers.
- [ ] Note whether the restricted-settings block appears for an `adb install` on the Pixel 9a. Then test installing the APK from Files or the browser, which is how judges will install it, and confirm the help card appears and works.
- [ ] Switch language to English, then Hindi: the hint card, spoken hints and screens follow; flow titles follow
- [ ] Turn the service off in Settings and reopen the app: it lands on the permission screen with that card marked Off
- [ ] Ready screen: Volume Down ×3 shows "Well done!"
- [ ] TalkBack on: every control has a label

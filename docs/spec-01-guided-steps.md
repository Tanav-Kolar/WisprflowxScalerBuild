# Spec 01 — Guided steps: highlight overlay, step engine, first flow, sanitizer

This is the second spec in the series. It builds on the Spec 00 skeleton as it exists in the repo now (native Accessibility button + Volume Down ×3 per DEC-011; no custom bubble). Extend existing code; do not rewrite it. Build only what is described here.

## Goal

Make Showhow actually guide someone through a task on a real phone, end to end, with no AI and no network:

> The user opens the listening sheet, taps **"अक्षर बड़े करें"** (Make text bigger), and Showhow draws a ring around what to tap next in the real Settings app, with a short hint, step by step until the text-size control, then shows a completion message. The user does every tap themselves.

This spec delivers:
1. **Highlight overlay** — a ring and hint card drawn over any app, plus a small control pill.
2. **Screen snapshot model** — one plain-Kotlin representation of the current screen that everything else works on.
3. **Step-source interface** — the seam where tier 1 (JSON flows, now) and tier 2 (planner, Spec 02) plug in.
4. **Step engine** — runs a flow, re-syncs to whatever screen the user is actually on.
5. **Flow format + first verified flow** — `flows/settings-text-size.json`.
6. **Sanitizer** — plain Kotlin, unit-tested, *not yet connected to any network*. Separate track: it does not depend on items 1–5 and can be built in parallel.

**Still no speech recognition, no spoken output, no AI, no network.**

## Fixed contract — be exact, do not substitute

### 1. Screen snapshot (`ScreenSnapshot.kt`)
- On each *settled* screen, the service copies the active window's tree into a plain Kotlin data structure and releases all `AccessibilityNodeInfo` objects immediately. No node objects are held between events.
- **Settled** = 150 ms with no further window-state, window-content or view-scrolled events.
- `ScreenSnapshot(packageName: String, elements: List<UiElement>, takenAtMs: Long, truncated: Boolean = false)`
- `UiElement(id: Int, parentId: Int?, className: String, viewId: String?, text: String?, desc: String?, clickable: Boolean, scrollable: Boolean, password: Boolean, visible: Boolean, bounds: Rect4)` where `Rect4` is a plain `(left, top, right, bottom)` Int data class (no `android.graphics.Rect`, so the type is JVM-testable).
- `id` is the node's index in depth-first order within this snapshot. It is only meaningful within one snapshot.
- Caps: depth 50 (as in `TreeDump`), 600 elements. If a cap is hit, keep what was collected and set `truncated = true`.
- Password nodes keep `password = true` and have `text` and `desc` set to `null` at copy time. Raw password text never enters a snapshot.
- **Self-event filtering:** `ShowhowService` ignores accessibility events where `event.packageName == packageName` and skips taking snapshots when `rootInActiveWindow?.packageName == packageName` (prevents overlay/sheet feedback loops and closing-sheet races; see `docs/challenges.md` CHG-002).
- Snapshots live in memory only. Never written to disk.
- All engine, matcher and sanitizer code takes `ScreenSnapshot`, never Android types, so it runs in JVM unit tests.

### 2. Flow format (`flows/*.json` + `flows/flow.schema.json`)
Flows are the single source of truth in `/flows`. The Android build reads them as assets directly from that folder (add `../../flows` as an assets source dir — do not copy files; the asset loader filters for `*.json` excluding `flow.schema.json`). The Python evals package will read the same files later.

```json
{
  "id": "settings-text-size",
  "version": 1,
  "title": { "hi": "अक्षर बड़े करें", "en": "Make text bigger" },
  "triggers": { "hi": ["अक्षर बड़े करो", "फ़ॉन्ट बड़ा करो"], "en": ["bigger text", "font size"] },
  "recordedOn": { "device": "NEEDS CLARIFICATION", "android": "NEEDS CLARIFICATION", "locale": "en-IN" },
  "steps": [
    {
      "id": "open-settings",
      "screen": { "package": "*" },
      "target": { "textAny": ["Settings", "सेटिंग्स"], "descAny": ["Settings", "सेटिंग्स"] },
      "hint": { "hi": "Settings ऐप खोलिए", "en": "Open the Settings app" },
      "notFoundHint": { "hi": "होम स्क्रीन पर Settings ऐप ढूँढिए", "en": "Find the Settings app on your home screen" }
    }
  ]
}
```

Rules:
- `screen.package`: an exact package name, or `"*"` for any (used for the launcher step, since launcher packages differ by phone). Optional `screen.anchor`: a matcher that must be present for the user to count as being on this screen.
- **Matcher** fields (all present fields must match; at least one of `viewId`, `textAny`, `descAny`, `textContains` is required):
  - `viewId` — exact resource id
  - `textAny` / `descAny` — exact match against any listed string, case-insensitive, whitespace trimmed
  - `textContains` — substring match, case-insensitive
  - `className` — optional exact class
  - `textAny` and `descAny` together mean "text matches any OR desc matches any".
- If several elements match, pick the first **visible** one in depth-first order. An optional `index` overrides this.
- **Ring target**: if the matched element isn't clickable, ring its nearest clickable ancestor (Settings rows are often a clickable layout around a non-clickable text).
- `completeOn` (last step only): `"interaction"` — the step completes on an explicit user interaction (`TYPE_VIEW_CLICKED` or `TYPE_VIEW_SELECTED`) whose element matches the target or sits inside its bounds, passed to the engine via a pure-Kotlin `UiInteraction` model (no raw `AccessibilityEvent` in engine code, and no false completion from background `TYPE_WINDOW_CONTENT_CHANGED` redraws; see `docs/challenges.md` CHG-003). Earlier steps complete by re-sync (see §4).
- `notFoundHint` is optional. If it's missing, use the generic not-found line (§3).
- Labels differ by OEM and language, so put every known variant in `textAny`. **Never use coordinates.**
- `flow.schema.json` is a JSON Schema (draft 2020-12) for this format. Unknown fields are rejected.

### 3. Highlight overlay (`Overlay.kt`)
Drawn by `ShowhowService` with `TYPE_ACCESSIBILITY_OVERLAY` (no `SYSTEM_ALERT_WINDOW`). Plain Android views, not Compose (as Spec 00 required).

Two windows:
- **Guide window** (ring + hint card): full-screen, `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE | FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS`, display-cutout mode set (`LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` / `ALWAYS` on API 30+), and the guide view subtracts its own `getLocationOnScreen` origin from every `Rect4` before drawing so coordinates align pixel-exactly with `getBoundsInScreen` across OEM notches/status bars (CHG-004). **It must never receive a touch:** every tap goes to the app underneath.
  - **Ring:** a rounded rectangle padded 8 dp beyond the target bounds, a 5 dp yellow (`#FFD600`) stroke inside a 2 dp black outline (visible on light and dark apps). It pulses gently (scale 1.0↔1.06, 1.2 s). Pulsing is off when the system animator duration scale is 0.
  - **Hint card:** placed above the ring if there's room, otherwise below. Black background, yellow border, Hindi line at 22 sp, English line beneath at 16 sp, max width 90% of the screen. It never covers the ring.
- **Control pill**: a small touchable window (`FLAG_NOT_FOCUSABLE` only). Height at least 56 dp, label **"रोकें"** (Stop). On the last step it also shows **"हो गया"** (Done), which completes the flow manually. Place it at the bottom edge, or at the top edge when the ring is in the bottom third of the screen, so it never covers the target.
- **Repositioning:** on every settled snapshot, recompute the target and move the ring. If the target moves off-screen or disappears, hide the ring and show the not-found state.
- **States the guide window can show:**
  - `ring + hint` — the target was found and is visible
  - `not found` — the target is not on this screen. If the screen has a scrollable element, show "नीचे स्क्रॉल करके देखिए" / "Try scrolling down". Otherwise show the step's `notFoundHint`, or the generic line "यह बटन अभी स्क्रीन पर नहीं दिख रहा" / "This button isn't on the screen right now".
  - `off path` — "आप रास्ते से हट गए हैं। पीछे जाने के लिए Back दबाइए" / "You've left the path. Press Back to go back."
  - `blocked app` — "इस ऐप में %s मदद नहीं करता" / "%s doesn't help in this app" (%s = the app name from the single source; never hardcode the name)
  - `done` — "शाबाश! आपने खुद कर लिया" / "Well done! You did it yourself." Show it for 3 s, then remove all windows.
- All overlay strings are string resources.
- Remove all windows on Stop, done, service unbind and `onDestroy`. Never leave an orphan window.

### 4. Step-source interface and engine (`StepSource.kt`, `StepEngine.kt`)

```kotlin
interface StepSource {
    /** Called on every settled snapshot while a session runs. Pure: no Android types. */
    fun next(session: SessionState, screen: ScreenSnapshot): StepDecision
}

sealed interface StepDecision {
    data class Show(val stepId: String, val targetElementId: Int, val hint: Hint, val isLast: Boolean) : StepDecision
    data class NotFound(val stepId: String, val hint: Hint?, val canScroll: Boolean) : StepDecision
    data object OffPath : StepDecision
    data object Blocked : StepDecision
    data object Done : StepDecision
}
```
- `SessionState` holds the goal (flow id), the current step index and a short history of step ids shown. It is immutable: the engine replaces it on each decision.
- `JsonFlowSource : StepSource` is tier 1 and the only implementation in this spec. Tier 2 (`PlannerSource`, Spec 02) will return the same `StepDecision` types and must need **no engine changes**. Keep this seam clean.
- **Re-sync rule** (this is how the engine advances and recovers, with no tap-by-tap state machine). On each settled snapshot, with current step `i` (every candidate step `k` must first match `step[k].screen.package` — exact or `"*"` — and optional `step[k].screen.anchor` before checking `step[k].target`, per CHG-006):
  1. If the foreground package is blocked (§5 blocklist): return `Blocked`.
  2. Look for the target of step `i+1`, then `i+2` and so on. If one is found on this screen, jump forward to it (the user tapped correctly, or got ahead on their own).
  3. **Wildcard-to-concrete package transition (CHG-001):** If `step[i].screen.package == "*"` and `step[i+1]` has a concrete `screen.package` matching `screen.packageName`, advance directly to `i+1` (returning `NotFound(i+1, ...)` with scroll hint if `i+1`'s target is currently off-screen), rather than matching a stray label like `"Settings"` inside the target app's own toolbar.
  4. Else if step `i`'s target is found: `Show(i)`.
  5. Else look backward from step `i-1` to 0. If one is found, jump back to it (the user pressed Back).
  6. Else, if step `i` has a non-`*` screen package and the foreground app is a different package: `OffPath`.
  7. Else: `NotFound(i)`.
  - A step whose `screen.package` is `"*"` is only eligible when `currentIndex <= 1` and `screen.packageName` does not match the next step's concrete package, so pressing Back to the home screen works while a stray `"Settings"` label inside another app can't pull the flow backward.
- The last step completes on `completeOn: "interaction"` or on the pill's "हो गया" → `Done`.
- **Wrong-tap recovery** is exactly the re-sync above. Reassuring lines, detours and voice are Spec 02. Do not add them here.
- Debug builds only: log each decision under logcat tag `SHOWHOW_ENGINE` (step id, decision type, target class and viewId; **no text values**). Release builds log nothing (R8 strips `Log`, as already set up).

### 5. Sanitizer (`sanitizer/Sanitizer.kt`) — separate track
This prepares for the tier-2 planner. **Nothing calls it over the network in this spec**, and `INTERNET` stays blocked by CI.

`fun sanitize(screen: ScreenSnapshot): SanitizeResult`

```kotlin
sealed interface SanitizeResult {
    data class Ok(val payload: SanitizedScreen, val localMap: Map<Int, Int>) : SanitizeResult // n -> UiElement.id, never serialized
    data class Blocked(val reason: String) : SanitizeResult
}
data class SanitizedScreen(val app: String, val elements: List<SanitizedElement>, val truncated: Boolean)
data class SanitizedElement(val n: Int, val role: String, val label: String)
```

Rules, applied in this order:
1. **Blocklist:** if `packageName` is on the blocklist, return `Blocked` and produce nothing else. The blocklist is a Kotlin constant set with one comment per entry. Start with banking, UPI and wallets (Google Pay, PhonePe, Paytm, BHIM, SBI YONO, HDFC, ICICI iMobile, Axis, Kotak), password managers (Bitwarden, 1Password, LastPass, Google Authenticator) and the system package installer. **`NEEDS CLARIFICATION`: verify each package id on the Play Store before committing; do not guess.** The engine (§4) uses the same set.
2. **Keep only actionable elements:** clickable and visible elements. A clickable element with no label of its own takes the first non-empty text or desc among its descendants.
3. **Drop** password elements entirely, as well as any clickable container that has a `password == true` descendant (CHG-005).
4. **Sort in reading order** (top-to-bottom, then left-to-right by bounds) and assign `n` from `1..k` so placeholder numbering is deterministic.
5. **Personal-content apps** (a second constant set: messaging, contacts, dialer, gallery, email, SMS): labels of clickable elements that sit inside a scrollable container become `<ITEM_1>`, `<ITEM_2>`… in reading order. This is where names and message previews live. Element roles and fixed controls (toolbar buttons, tabs, FAB) keep their labels.
6. **Mask inside labels:** emails and Indian UPI handles (`\S+@\S+`) → `<EMAIL>`, URLs → `<URL>`, `+91`-style phone numbers → `<NUMBER>`, any run of 4+ digits (with or without spaces or dashes) → `<NUMBER>` (CHG-005).
7. **Length:** labels over 40 characters become `<TEXT_n>`, because long text is usually content, not UI. Labels are otherwise trimmed and whitespace-collapsed.
8. `role` is derived from `className` (`button`, `text_field`, `checkbox`, `switch`, `tab`, `list_item`, `image`, `other`). It is never a raw class name with a package in it.
9. `localMap` (`n` → element id) stays on the phone. Placeholder-to-original mappings are never put in the payload.

`NEEDS CLARIFICATION`: rule-based name detection is a known gap outside personal-content apps (for example a contact name shown in a non-messaging app). Note it in the decision log as an accepted limitation. Don't attempt NLP here.

Debug builds only: a switch on the main screen, **"Log sanitized payload"**, logs `SanitizedScreen` as JSON under `SHOWHOW_SANITIZED` on each settled snapshot. It's in memory and off by default, like the tree dump.

### 6. Listening sheet: start a flow without voice
- Under the mic button, add the heading **"आप क्या करना चाहते हैं?"** (What do you want to do?) and one large button per bundled flow (title `hi` above `en`; minimum height 64 dp).
- Tapping a flow closes the sheet, returning the user to the app they were in, and starts the session in the service. A simple companion-object reference to the running service is fine. If the service isn't connected, show the existing "turn on the service" guidance instead.
- Only one session runs at a time. Starting a new one stops the old one.
- The mic button still shows "Coming soon", and `RECORD_AUDIO` permission is requested only when the user taps the mic button (not automatically in `onCreate()`, so it never interrupts tapping a guided flow; CHG-007).

### 7. Accessibility config changes
- Add `typeViewScrolled` (needed to reposition the ring) and `typeWindowsChanged`.
- No other new capabilities. In particular no gestures, no `canPerformGestures` and no screenshots.

### 8. The first flow: `flows/settings-text-size.json`
Steps: **Settings icon (any launcher) → Display row → text-size row → the font-size control** (last step, `completeOn: "interaction"`).
- Put every known label variant in `textAny`: stock or Pixel ("Display", "Display & touch", "Display size and text", "Font size") and Samsung One UI ("Display", "Font size and style"), plus Hindi-locale equivalents if known.
- **The coding agent cannot see the phone.** Write the flow with best-known labels and mark `recordedOn` and any uncertain matcher `NEEDS CLARIFICATION`. The human fixes it from `SHOWHOW_TREE` dumps on their phone; that edit is what makes the flow "verified".

### 9. Dependencies
- `kotlinx-serialization-json` (an official Kotlin library, plus the `org.jetbrains.kotlin.plugin.serialization` Gradle plugin) is allowed for flow parsing and payload JSON. `org.json` is not usable in JVM unit tests.
- No other new dependencies.

### 10. CI
- Keep the existing boundary grep unchanged: no `performAction`, `dispatchGesture`, `SYSTEM_ALERT_WINDOW` or `INTERNET` in `android/app/src/main`.
- The evals job also validates every `flows/*.json` against `flows/flow.schema.json` (add `jsonschema` to the evals test extras). This shared contract is what the eval harness will rely on.
- Android unit tests (`testDebugUnitTest`) must include the suites in "Verify" below.

### 11. Decision log and docs (required in the same change, per AGENTS.md)
- New entries:
  - two-window overlay (non-touchable guide + touchable pill)
  - `ScreenSnapshot` as the only screen model
  - step-source seam
  - re-sync as navigation and recovery
  - sanitizer rules, including the accepted name-detection gap
  - blocked apps get no guidance, not just no cloud
  - `kotlinx-serialization` exception
- Fix stale anchors: DEC-002 still points at the deleted `Bubble.kt`, and DEC-003 points at the deleted `Prefs.kt`. Mark DEC-003 `Superseded by DEC-011` and point DEC-002 at `Overlay.kt`.
- AGENTS.md rule 3: replace "currently only the bubble position" with "currently nothing".
- README "What works so far": add guided flows and the Settings text-size flow. Keep the plain statement that voice and AI aren't built yet.

## Boundaries — non-negotiable
- The app never taps, types, scrolls or submits for the user. No `performAction`, no gesture dispatch. The guide window is never touchable.
- No network calls. The sanitizer exists but sends nothing.
- Nothing about the user or the screen is written to disk: no snapshots, no session state, no sanitized payloads. Flows are read-only assets.
- No coordinates in flows. Ever.

## Out of scope
Speech recognition, spoken hints (TTS), intent matching from free text, the planner (tier 2) and any model, network permission, the WhatsApp send-photo flow, reassuring recovery lines and detours, the "What Showhow sends" screen, the eval harness itself, screenshots (tier 3), saving draft flows, onboarding changes, release signing.

If something here is ambiguous, write `NEEDS CLARIFICATION:` in a comment and continue, rather than inventing scope.

## Verify before you finish
Run these and report actual output, not a summary:
1. `./gradlew assembleDebug testDebugUnitTest` passes, and the CI boundary grep passes.
2. JVM unit tests exist and pass for:
   - **Matcher:** `textAny` / `descAny` / `textContains` / `viewId`; case and whitespace handling; ring falls back to the clickable ancestor; first-visible selection; `index`.
   - **Engine re-sync,** with hand-built snapshots: normal forward progress; user skips ahead; user presses Back; off-path in another app; not-found with and without a scrollable element; blocked package; last-step completion; a `"*"` step is not matched backward.
   - **Sanitizer:** each rule above. Plus a **leak test**: build a snapshot containing a known set of PII tokens (an email, a 10-digit number, `+91 98xxxxxxxx`, a long message, a password field, contact names inside a messaging app's list), serialize the `Ok` payload, and assert that **none** of those tokens appears anywhere in it. Blocked packages return `Blocked` with no payload.
3. `pytest` in `/evals` passes, including the flow-schema validation.
4. List which checks below you could not verify yourself, so the human can run them.

Manual checks on a real phone (the human will run these):
- [ ] Fix `settings-text-size.json` from `SHOWHOW_TREE` dumps; flow validates in CI
- [ ] Sheet → "अक्षर बड़े करें" → sheet closes, ring appears on the Settings icon on the home screen
- [ ] Each step: ring sits exactly on the target (check near the status bar and the notch), hint never covers it, taps reach the app
- [ ] Scrolling in Settings moves the ring with the row; a row scrolled off-screen shows the scroll hint
- [ ] Tapping a wrong row and pressing Back returns the guide to the right step; opening another app shows the off-path line
- [ ] Last step: adjusting the font control (or "हो गया") shows the completion message; all windows disappear
- [ ] "रोकें" stops at any step; disabling the service mid-flow leaves no orphan window
- [ ] Opening a blocked app (e.g. a UPI app) during a session shows the blocked line and no ring
- [ ] Debug: `adb logcat -s SHOWHOW_ENGINE SHOWHOW_SANITIZED` shows decisions and payloads with no raw names or numbers; release build logs nothing

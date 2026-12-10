# Showhow — Engineering Challenges & Solutions

A running log of real-world Android, accessibility, privacy, and UX challenges caught while designing and building Showhow. Each entry has a **technical summary** (for engineering reference) and a **spoken script** (ready to explain to judges or record in a demo voiceover).

---

## CHG-001 — The `"Settings"` Toolbar Trap (Wildcard Step Re-Sync)
- **Area:** Spec 01 — Step Engine & Re-Sync
- **The Problem (Simple & Technical):**
  The first step of a flow often uses a wildcard package (`screen.package = "*"`) because every Android OEM uses a different home-screen launcher. For example, step 0 targets `"Settings"` on any launcher, and step 1 targets `"Display"` inside `com.android.settings`.
  On many phones, `"Display"` starts below the fold, while the Settings app's own top ActionBar literally contains the text `"Settings"`. Under a naive re-sync rule, when `"Display"` isn't visible yet, the engine falls back to step 0 and matches the `"Settings"` header *inside* Settings—trapping the yellow ring on a non-clickable title bar instead of telling the user to scroll down.
- **The Fix:**
  1. When `step[i].screen.package == "*"` and the foreground app already matches `step[i+1].screen.package` (e.g. `com.android.settings`), advance directly to `i+1` even if `i+1`'s target isn't visible yet (showing the *"Try scrolling down"* hint).
  2. Only allow matching a `"*"` step when `currentIndex <= 1` and the foreground app is not the next step's target package—so pressing Back to the home screen still works, while stray `"Settings"` labels inside Settings can never pull the user backward.
- **Judge / Video Voiceover:**
  > "Android launchers vary across Xiaomi, Samsung, and Pixel, so our first step has to work on any home screen. We caught a subtle edge case where, once Settings opened, our engine saw the word 'Settings' in the top title bar and got stuck ringing the header instead of telling the user to scroll down for Display. Fixing our re-sync engine to recognize package transitions solved this cleanly without hardcoding a single OEM launcher."

---

## CHG-002 — Self-Event Feedback Loops & Closing-Sheet Race Condition
- **Area:** Spec 01 — `AccessibilityService` & Overlay Lifecycle
- **The Problem (Simple & Technical):**
  Showhow listens to `TYPE_WINDOW_CONTENT_CHANGED` and `TYPE_WINDOWS_CHANGED` so it can move the highlight ring when the user scrolls or navigates. Because Showhow draws two `TYPE_ACCESSIBILITY_OVERLAY` windows of its own (the guide ring and the touchable Stop pill), updating those overlays or tapping Stop emits accessibility events from our own package (`app.showhow`). Without filtering, drawing the ring triggers another snapshot, which redraws the ring—causing a feedback loop.
  Similarly, tapping a flow in `ListenSheetActivity` calls `finish()` asynchronously. If the engine snapshots immediately, `rootInActiveWindow` can still be Showhow's own closing sheet rather than the app underneath, flashing a false `OffPath` state.
- **The Fix:**
  Ignore all accessibility events where `event.packageName == packageName`, and skip taking snapshots whenever `rootInActiveWindow?.packageName == packageName`. Wait for the first settled snapshot of the underlying app before rendering the step.
- **Judge / Video Voiceover:**
  > "An accessibility service watches every window change on the phone—including its own overlay and bottom sheet. If you're not careful, drawing a highlight ring triggers an event that makes the app redraw the ring in a loop, or snapshot its own closing menu. We filter out our own package at the service boundary so Showhow only ever reacts to the app the user is actually using."

---

## CHG-003 — Last-Step Completion on Sliders Without False Positives
- **Area:** Spec 01 — Interaction Detection (`completeOn: "interaction"`)
- **The Problem (Simple & Technical):**
  The final step of the text-size flow is a `SeekBar` slider (not a standard button). Dragging a slider doesn't always emit `TYPE_VIEW_CLICKED`—it often emits `TYPE_VIEW_SELECTED` or a state change instead. Conversely, `TYPE_WINDOW_CONTENT_CHANGED` fires constantly in the background on Settings screens (animations, live text previews, clock ticks). Treating any content change on the target as "done" would auto-complete the flow the instant the page opens, before the user touches anything.
  Additionally, passing raw Android `AccessibilityEvent` objects into the engine would break our pure-Kotlin JVM testability.
- **The Fix:**
  Introduce a pure-Kotlin `UiInteraction` model at the engine boundary. Complete `completeOn: "interaction"` only on explicit user interaction (`TYPE_VIEW_CLICKED` or `TYPE_VIEW_SELECTED` matching the target or its descendants), and keep the touchable **"हो गया" (Done)** button on the control pill as a reliable manual completion path for custom OEM sliders.
- **Judge / Video Voiceover:**
  > "Completing a step on a button tap is easy, but font size in Android Settings is a slider—and Settings screens fire background redraw events constantly. If you trigger completion on generic screen changes, the guide congratulates the user before they've even touched the slider. We split explicit user interactions into a pure-Kotlin event model and pair it with a clear 'Done' button on the control pill so it works reliably across OEMs."

---

## CHG-004 — Pixel-Exact Ring Alignment Across Notches, Punch-Holes & OEM Insets
- **Area:** Spec 01 — `TYPE_ACCESSIBILITY_OVERLAY` Drawing
- **The Problem (Simple & Technical):**
  `AccessibilityNodeInfo.getBoundsInScreen()` always returns coordinates relative to the physical top-left `(0, 0)` of the display. However, even with `FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS` and display-cutout flags, different Android OEMs and versions (especially API 30+) sometimes offset full-screen overlay windows by the status-bar or camera-cutout height. Drawing raw `Rect4` coordinates directly onto the overlay `Canvas` causes the highlight ring to land 80–120 px too low—highlighting the wrong row.
- **The Fix:**
  Inside the guide overlay view, query `getLocationOnScreen(windowOrigin)` before drawing and subtract `(windowOrigin[0], windowOrigin[1])` from every `Rect4` bound. This guarantees pixel-exact alignment regardless of OEM status bars, camera cutouts, gesture bars, or split-screen layouts.
- **Judge / Video Voiceover:**
  > "Accessibility node bounds are measured from the very top-left pixel of the glass, but different Android phones secretly shift overlay windows down below the status bar or camera notch. Instead of trusting window flags alone, our overlay measures its own on-screen origin before drawing and subtracts the offset—so the yellow ring lands pixel-perfect on the target button on every device."

---

## CHG-005 — India-Specific PII Leaks in the Sanitizer (UPI Handles & Password Wrappers)
- **Area:** Spec 01 — On-Device Sanitizer
- **The Problem (Simple & Technical):**
  1. **UPI IDs:** Standard email regexes require a dot in the domain (`user@example.com`), which misses Indian UPI handles like `rahul@okhdfcbank` or `9876543210@ybl`.
  2. **Clickable password wrappers:** Even though `ScreenSnapshot` nulls `text` and `desc` on `password == true` nodes, a clickable parent container wrapping a password `EditText` could still be emitted as an actionable element.
  3. **Deterministic placeholder numbering:** Assigning `<ITEM_1>` and `<TEXT_n>` before sorting elements in reading order causes non-deterministic numbering.
- **The Fix:**
  1. Match `@`-handles without requiring a domain dot (e.g., `\S+@\S+`) so both emails and UPI IDs are masked.
  2. Drop any clickable container that has a `password == true` descendant.
  3. Sort kept elements into reading order (top-to-bottom, left-to-right) *before* assigning `n`, `<ITEM_k>`, and `<TEXT_n>`.
- **Judge / Video Voiceover:**
  > "Because Showhow is built for India, standard Western PII regexes aren't enough—an email filter that expects `.com` completely misses UPI IDs like `name@okaxis` or `phone@ybl`. We caught that early, tightened our on-device sanitizer to mask UPI handles and drop password wrappers completely, and backed it with an automated leak test in CI."

---

## CHG-006 — Screen & Anchor Gating During Re-Sync
- **Area:** Spec 01 — Flow Matcher & Step Engine
- **The Problem (Simple & Technical):**
  Short button labels like `"Display"`, `"Next"`, or `"More"` appear in dozens of unrelated apps. If the re-sync loop scans forward/backward for matching `target` labels without first verifying `screen.package` and optional `screen.anchor`, a stray button in another app could falsely advance or hijack the flow.
- **The Fix:**
  Require every step candidate in the re-sync loop to pass `screen.package` (exact match or `"*"`) **and** `screen.anchor` (when defined) before evaluating `step.target`.
- **Judge / Video Voiceover:**
  > "Generic labels like 'Display' or 'Next' show up everywhere on a phone. Our re-sync engine always validates the foreground app package and optional screen anchor before matching any button, so a lookalike button in another app can never hijack the user's guide."

---

## CHG-007 — Permission Interruptions & Asset Filtering Polish
- **Area:** Spec 01 — Listening Sheet UX & Shared `/flows` Assets
- **The Problem (Simple & Technical):**
  1. **Premature mic prompt:** `ListenSheetActivity` currently requests `RECORD_AUDIO` immediately in `onCreate()`. In Spec 01 (before voice is built), prompting for mic permission every time the sheet opens interrupts older users who just want to tap a guided flow button.
  2. **Shared `/flows` asset folder:** Mounting `../../flows` directly as an Android assets directory keeps one source of truth between Android and Python evals, but also bundles `flow.schema.json` and `README.md` into Android assets.
- **The Fix:**
  1. Request `RECORD_AUDIO` only when the user actually taps the mic button, keeping the guided-flow buttons one tap away.
  2. Filter bundled flow assets strictly to `*.json` excluding `flow.schema.json`.
- **Judge / Video Voiceover:**
  > "Small friction matters enormously for first-time smartphone users. Deferring the microphone permission dialog until they actually tap the mic keeps our guided tasks one tap away—and sharing the `/flows` folder directly between Android and Python evals means our schema tests validate the exact JSON files the app ships."

---

## CHG-008 — Horizontal Home-Screen Pagers Triggering "Try Scrolling Down"
- **Area:** Spec 01 — Not-Found Hint Priority (Caught on Pixel 9a)
- **The Problem (Simple & Technical):**
  Android home-screen launchers mark their horizontal workspace as `scrollable = true`. When the Settings icon wasn't on page 1 of the home screen, `NotFound` saw `canScroll = true` and overrode the step's tailored `notFoundHint` with the generic *"नीचे स्क्रॉल करके देखिए / Try scrolling down"*—which on a home screen opens the notification shade instead of finding the Settings app.
- **The Fix:**
  Always prefer a step's explicit `notFoundHint` when present (e.g., *"Find the Settings app on your home screen or swipe up for all apps"*), and fall back to *"Try scrolling down"* only when `notFoundHint` is absent and `canScroll` is true.
- **Judge / Video Voiceover:**
  > "When we tested on a real Pixel 9a, the home screen reported itself as scrollable—because you can swipe sideways between pages—so our app told the user to 'scroll down', which opens notifications instead of Settings. Prioritizing step-specific hints over the generic scroll fallback fixed that immediately."

---

## CHG-009 — Clipped Edge Slivers & Off-Screen Ring Borders on Full-Width Rows
- **Area:** Spec 01 — Overlay Geometry & Visibility Threshold (Caught on Pixel 9a)
- **The Problem (Simple & Technical):**
  1. Android's accessibility tree marks a list row as `visible = true` even when only a ~30 px sliver is peeking above the 3-button navigation bar. Ringing that sliver creates an untappable strip right above the system Home/Back buttons.
  2. Full-width Settings rows span `x = 0..screenWidth`. Adding `8 dp` ring padding pushed the left and right borders off-screen, making the ring look like two floating horizontal yellow lines instead of a closed rounded rectangle.
- **The Fix:**
  1. Require at least `48 dp` of vertical overlap inside the usable viewport (between status bar and nav bar) before drawing a ring; otherwise show *"Try scrolling down"*.
  2. Clamp `ringRect` within `[6 dp .. width - 6 dp]` horizontally and `[6 dp .. height - 6 dp]` vertically so full-width rows always render as a closed rounded rectangle.
- **Judge / Video Voiceover:**
  > "On Android, a list item counts as 'visible' even when only a tiny sliver is peeking behind the navigation bar—and full-width rows push an unpadded highlight ring off the left and right edges of the glass. We added a 48 dp minimum-visibility check so clipped rows prompt the user to scroll down, and clamped the ring inside the screen edges so every highlight renders as a crisp, closed box."

---

## CHG-010 — Wildcard Step Missing `OffPath` in Unrelated Apps & Tech-Jargon Copy
- **Area:** Spec 01 — Re-Sync & Plain-Language UX (Caught on Pixel 9a)
- **The Problem (Simple & Technical):**
  1. Step 0 uses `screen.package = "*"` so it works across OEM launchers. Because `"*"` matched any package, opening an unrelated app like Pinterest while on step 0 showed the launcher `notFoundHint` instead of `OffPath`.
  2. Phrases like *"home screen"* and *"swipe up for all apps"* are smartphone jargon that older and first-time users often don't understand.
- **The Fix:**
  1. Resolve the device's default launcher package at session start via `PackageManager.resolveActivity(Intent(ACTION_MAIN).addCategory(CATEGORY_HOME))` (zero extra permissions) and pass `homePackage` into `JsonFlowSource`. Any non-launcher, non-target app on a `"*"` step now returns `OffPath`.
  2. Replace jargon with plain physical guidance: *"नीचे से उंगली ऊपर खिसकाइए और Settings (⚙️) खोलिए / Slide your finger up from the bottom, then open Settings (⚙️)"*.
- **Judge / Video Voiceover:**
  > "Testing on a real phone immediately exposed two things: first, our wildcard home-screen step couldn't tell when someone wandered into Pinterest, so we now query Android's default launcher package at runtime to detect off-path apps cleanly. Second, we stripped out tech jargon like 'home screen' and 'swipe up' in favor of plain physical instructions like 'slide your finger up from the bottom'."

---

## CHG-011 — Highlighting the Real System Back Button on `OffPath` Across OEMs
- **Area:** Spec 01 — Off-Path Recovery UX (Caught on Pixel 9a)
- **The Problem (Simple & Technical):**
  Telling an older user *"Press Back to go back"* when they wander into Pinterest or BookMyShow isn't enough if they don't know which icon is Back. Hardcoding the bottom-left corner would fail on Samsung phones (where Back is on the bottom-right) and on gesture-navigation phones (where there is no Back button).
- **The Fix:**
  Add the read-only `flagRetrieveInteractiveWindows` flag so `ShowhowService` can inspect `TYPE_SYSTEM` windows on `OffPath`, locate the real `:id/back` / `"Back"` button bounds across any OEM layout, ring it with the yellow highlight (moving the Stop pill to the top), and fall back gracefully to text-only guidance in gesture navigation.
- **Judge / Video Voiceover:**
  > "Even a 'Press Back' message can leave a first-time user stuck if they don't know where Back is—and Samsung puts Back on the right while Pixel puts it on the left. By reading the system navigation bar window in read-only mode, Showhow finds the exact Back button on any phone and puts the yellow ring right around it."

---

## CHG-012 — Scroll-Direction Awareness When Overshooting to the Bottom of a List
- **Area:** Spec 01 — Scrollable List Hints (Caught on Pixel 9a)
- **The Problem (Simple & Technical):**
  When a user scrolls quickly past the target row all the way to the bottom of Settings, a static *"Try scrolling down"* prompt tells them to keep scrolling in a direction that is already at its end.
- **The Fix:**
  Record read-only `ACTION_SCROLL_FORWARD` (`canScrollForward`) and `ACTION_SCROLL_BACKWARD` (`canScrollBackward`) availability from `AccessibilityNodeInfo.actionList` on scrollable nodes in `ScreenSnapshot`. When at the bottom (`canScrollBackward && !canScrollForward`), prompt *"ऊपर स्क्रॉल करके देखिए / Try scrolling up"*; when in the middle (`both`), prompt *"ऊपर या नीचे स्क्रॉल करके देखिए / Try scrolling up or down"*; and for clipped edge slivers, point toward the edge where the target is peeking.
- **Judge / Video Voiceover:**
  > "Older users often flick past a setting and land at the very bottom of the page. Instead of blindly repeating 'scroll down', Showhow checks which scroll directions the list actually supports—so if you're at the bottom, it immediately tells you to scroll back up."

---

## CHG-013 — Visualizing Redacted Screens Without Capturing Pixels & Opaque `<ITEM_n>` Contact Selection
- **Area:** Spec 02 — "What Showhow sends" UX & Privacy Model (Caught on Pixel 9a)
- **The Problem (Simple & Technical):**
  1. Testing "Check this screen" over WhatsApp produced a flat list of `<ITEM_1>..<ITEM_n>`, which makes it hard for users and judges to picture *where* those redacted items sit on the real screen—while taking a real screenshot (`takeScreenshot()`) would pull raw profile photos and image pixels into memory.
  2. Redacting chat names to `<ITEM_n>` also means a future cloud AI planner cannot see which contact row corresponds to *"Ramesh"*.
- **The Fix:**
  1. Carry `Rect4` element bounds into `AuditEntry` (in-memory only) and render a scaled 2D **Layout** wireframe tab in `SendsActivity` showing kept buttons and blurred `<ITEM_n>` blocks at their exact screen coordinates—zero screenshots, zero pixels.
  2. Keep `<ITEM_n>` opaque to the cloud planner: the cloud AI guides navigation around the contact list (e.g., Search, Attach, Send) while the user taps the contact themselves (with optional local/on-device matching possible later in Spec 03+ using the on-device `localMap`).
- **Judge / Video Voiceover:**
  > "When you test Showhow on WhatsApp, you want to see the actual screen with names blurred—not just a wall of JSON. Instead of taking screenshots, we use the accessibility layout coordinates we already have to draw a live wireframe with every personal row blurred out, and we keep those names completely opaque to the cloud AI."

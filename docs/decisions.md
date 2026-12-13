# Showhow — Project Decision Log

This document records every major/pivotal decision made across security, privacy, masking/sanitization, accessibility, user flow, data storage, and architecture. It serves two purposes:
1. **Jury prep**: quick, defensible explanations of *why* Showhow is designed the way it is.
2. **Hackathon reimplementation checklist**: exact anchors for every safeguard and UX detail so nothing gets dropped under time pressure.

---

## DEC-001 — Strictly Read-Only AccessibilityService (Zero Action Execution)
- **Date:** 2026-12-09
- **Category:** Security / Accessibility
- **Decision:** Showhow's `AccessibilityService` is strictly read-only. It never calls `performAction`, `dispatchGesture`, or injects input on the user's behalf. This boundary is enforced automatically in CI.
- **Why:** Accessibility services on Android have high privilege and are frequently abused by malware/scamware (especially around UPI/banking apps in India). Making the app incapable of clicking or typing eliminates an entire class of financial/security risks and builds trust with older users and their families.
- **Jury Talking Point:** "Showhow is architecturally incapable of tapping or typing for the user — our CI literally fails the build if `performAction` or `dispatchGesture` ever appears in the codebase. The user always stays in control of every tap."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/ShowhowService.kt`, `.github/workflows/ci.yml` (boundary grep step), tagline in `strings.xml` (`"Showhow सिर्फ़ रास्ता दिखाता है — दबाना आपको है"`).

## DEC-002 — Use `TYPE_ACCESSIBILITY_OVERLAY` Instead of `SYSTEM_ALERT_WINDOW`
- **Date:** 2026-12-09
- **Category:** Security / Accessibility / User Flow
- **Status:** Active (`Overlay.kt` in Spec 01; floating help button moved to native Accessibility button in DEC-011).
- **Decision:** Draw any in-app overlays (step highlight ring, hint card, and control pill) using `WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY` instead of requesting the `SYSTEM_ALERT_WINDOW` ("Draw over other apps") permission.
- **Why:** Older and first-time users already have to navigate Android's Accessibility settings (and Restricted Settings on Android 13+). Requiring a second special permission increases drop-off and expands the app's permission footprint unnecessarily.
- **Jury Talking Point:** "We avoid asking for the 'Draw over other apps' permission entirely by using `TYPE_ACCESSIBILITY_OVERLAY`, which cuts onboarding friction in half while staying within Android's accessibility security model."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/Overlay.kt`, `.github/workflows/ci.yml` (blocks `SYSTEM_ALERT_WINDOW`).

## DEC-003 — Strict Data Minimization & No Cloud/ADB Backup *(Strengthened by DEC-011)*
- **Date:** 2026-12-09
- **Category:** Privacy / Data Storage
- **Status:** Partially superseded / strengthened by DEC-011 (`Prefs.kt` and bubble-position persistence were removed — Showhow now stores zero bytes on disk).
- **Decision:** Set `android:allowBackup="false"` in the manifest, make zero network calls in the skeleton (enforced in CI), and persist **only** the floating bubble's side and Y-coordinate on disk. No screen content, user profile, or debug flags are stored on disk.
- **Why:** An accessibility app sees sensitive personal and financial screens. Minimizing stored state and disabling automatic backup ensures nothing sensitive can leak via ADB backup or Google Drive cloud backup.
- **Jury Talking Point:** "Showhow disables cloud/ADB backups and stores zero user or screen data on disk — after DEC-011 removed the custom bubble, it literally writes nothing to disk at all."
- **Implementation Anchor:** `android/app/src/main/AndroidManifest.xml` (`allowBackup="false"`), `.github/workflows/ci.yml` *(CI `INTERNET` ban superseded by DEC-027; `allowBackup="false"` and zero-bytes-on-disk still enforced)*. *(Originally also anchored in `Prefs.kt`, removed in DEC-011.)*

## DEC-004 — Multi-Modal Accessible Entry Points (Non-Destructive Shortcuts) *(Superseded by DEC-011)*
- **Date:** 2026-12-09
- **Category:** Accessibility / User Flow
- **Status:** Superseded by DEC-011 (removed custom 72dp floating bubble to avoid two competing floating icons on screen).
- **Decision:** Provide three ways to open the listening sheet from any app: (1) a 72dp high-contrast yellow/black `"मदद"` floating bubble that snaps to screen edges and hides on long-press, (2) Volume Down pressed 3× within 1.2s without consuming the key event, and (3) the system Accessibility button/shortcut. Both Volume Down ×3 and the system Accessibility button also re-show the bubble if hidden.
- **Why:** Older users have varying motor and visual needs: 72dp exceeds the 48dp accessibility minimum for easier tapping; high-contrast yellow/black stands out on any app; and not consuming Volume Down guarantees normal phone volume control still works. Re-showing the bubble from either shortcut prevents users from permanently "losing" the button after an accidental long-press.
- **Jury Talking Point:** "Every entry point is designed for older and first-time users — a 72dp high-contrast 'मदद' button, plus non-destructive hardware and system shortcuts that always recover the button if it was accidentally hidden."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/Bubble.kt`, `VolumePressCounter.kt`, `ShowhowService.kt` (`onKeyEvent`, `buttonCallback`).

## DEC-005 — Isolated Translucent Task for the Listening Sheet
- **Date:** 2026-12-09
- **Category:** User Flow / Security
- **Decision:** `ListenSheetActivity` uses a translucent theme, `launchMode="singleInstance"`, `taskAffinity=""`, `excludeFromRecents="true"`, and `android:exported="false"`.
- **Why:** Opening the sheet in its own task ensures that closing it (by tapping outside or pressing Back) drops the user straight back into whatever app they were using (WhatsApp, YouTube, Settings) rather than dumping them into Showhow's main screen. Marking it `exported="false"` prevents third-party apps from spoofing or launching it directly.
- **Jury Talking Point:** "Showhow's listening sheet floats directly over the app you're stuck in, and dismissing it returns you right back to that app without breaking your place or cluttering Recents."
- **Implementation Anchor:** `android/app/src/main/AndroidManifest.xml`, `android/app/src/main/java/app/showhow/ListenSheetActivity.kt`, `android/app/src/main/res/values/themes.xml`.

## DEC-006 — Live Service Connection State Instead of `Settings.Secure` Polling
- **Date:** 2026-12-09
- **Category:** Accessibility / User Flow
- **Decision:** `MainActivity` displays service status from live Compose state (`ShowhowService.isConnected`, toggled in `onServiceConnected`, `onUnbind`, and `onDestroy`) instead of parsing `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`.
- **Why:** On popular Indian Android OEM skins (MIUI, ColorOS, FunTouch, OneUI), aggressive battery managers can kill an accessibility service while `Settings.Secure` still lists it as enabled. Tracking live connection state gives the user truthful status immediately.
- **Jury Talking Point:** "Instead of trusting Android's settings flag — which often stays 'on' even after Xiaomi or Realme kills a background service — Showhow reports live service binding state so users immediately know if the assistant is actually active."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/ShowhowService.kt` (`isConnected`), `android/app/src/main/java/app/showhow/MainActivity.kt`.

## DEC-007 — Debug-Only Tree/Tap Logging with Masking, Depth Cap, Auto-Reset, and R8 Stripping
- **Date:** 2026-12-09
- **Category:** Privacy & Masking / Security
- **Decision:** Screen-tree (`SHOWHOW_TREE`) and click (`SHOWHOW_CLICK`) logging is gated behind `BuildConfig.DEBUG` and an in-memory toggle (`ShowhowService.dumpTree`, resets to `false` on restart). When enabled, it masks both `text` and `contentDescription` as `<password>` for password nodes, caps recursion at `MAX_DEPTH = 50`, never writes to disk, and release builds strip all `android.util.Log` calls via R8 (`-assumenosideeffects`).
- **Why:** Developers need screen-tree dumps to build and debug flows, but leaving a persisted toggle on could leak OTPs/messages to logcat, deep WebView trees can cause stack/jank issues, and custom PIN fields sometimes leak via `contentDescription`. Defense-in-depth ensures release APKs cannot log anything.
- **Jury Talking Point:** "Our developer tree-dump tool is strictly debug-only, resets to off on every restart, redacts password text and descriptions, and is completely stripped out of release builds at compile time by R8."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/TreeDump.kt`, `ShowhowService.kt` (`dumpTree`), `android/app/proguard-rules.pro`.

## DEC-008 — Graceful Recovery for Permanent Microphone Permission Denial
- **Date:** 2026-12-09
- **Category:** User Flow / Accessibility
- **Decision:** `ListenSheetActivity` detects when `RECORD_AUDIO` is permanently denied ("Don't ask again"), surfaces an **Open App settings** button (and routes mic taps there), and re-checks permission in `onResume()`.
- **Why:** Older users frequently tap "Deny" by mistake. Without a direct path to App Settings, repeated permission requests silently fail and leave the app appearing broken.
- **Jury Talking Point:** "If a user accidentally denies microphone access twice, Showhow doesn't silently break — it gives a one-tap path to App Settings and resumes automatically as soon as permission is granted."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/ListenSheetActivity.kt`, `android/app/src/main/res/values/strings.xml`.

## DEC-009 — Server Container Hardening (Non-Root User & Loopback Binding)
- **Date:** 2026-12-09
- **Category:** Security
- **Decision:** Run the FastAPI/Uvicorn process as a non-root user (`app`) inside Docker and bind the Compose port to `127.0.0.1:8000:8000` by default.
- **Why:** Running containers as root increases blast radius if a dependency or endpoint is compromised, and binding to `0.0.0.0` exposes local dev servers on shared Wi-Fi networks (such as hackathon Wi-Fi).
- **Jury Talking Point:** "Even our minimal backend follows container least-privilege out of the box: non-root runtime user and localhost-only port binding during development."
- **Implementation Anchor:** `server/Dockerfile`, `server/docker-compose.yml`.

## DEC-010 — Unsanitized Eval Recordings Never Committed to Git
- **Date:** 2026-12-09
- **Category:** Privacy & Masking / Data Storage
- **Decision:** `evals/fixtures/private/` is gitignored and documented as the holding area for unsanitized screen recordings; only sanitized recordings may enter the committed eval set.
- **Why:** Real phone captures inevitably contain personal contacts, phone numbers, and messages. Separating private raw captures from sanitized fixtures prevents accidental PII leaks in an open-source repo.
- **Jury Talking Point:** "Our evaluation harness separates raw phone captures from committed benchmarks — unsanitized fixtures live in a gitignored private directory so real user data never enters git history."
- **Implementation Anchor:** `.gitignore`, `evals/README.md`.

## DEC-011 — Native Accessibility Button Only (Remove Custom Floating Bubble & Zero On-Device Storage) *(Zero-storage clause superseded by DEC-044)*
- **Date:** 2026-12-09
- **Category:** Accessibility / User Flow / Data Storage
- **Decision:** Remove the custom 72dp yellow floating `Bubble` overlay (and `Prefs.kt`), keeping only two entry points: (1) Android's native Accessibility button/shortcut branded with our custom high-contrast yellow/black microphone adaptive icon (`@mipmap/ic_launcher`), and (2) Volume Down pressed 3× within 1.2s (non-consuming). Instruct users during setup to enable both `Use Showhow` and `Showhow shortcut` (and optionally set Android's Accessibility button size to Large).
- **Why:** Showing both a custom 72dp floating bubble and Android's native accessibility floating button creates visual clutter and confusion for older users. Relying on Android's native shortcut gives one unmistakable floating icon, eliminates ~190 lines of custom `WindowManager` overlay/drag/rotation code, avoids OEM overlay glitches, and removes the last `SharedPreferences` file so the app now stores **zero bytes** on disk. Tradeoff accepted: setup requires toggling both `Use Showhow` and `Showhow shortcut`, and Android controls the button's outer size (mitigated by filling the adaptive-icon safe zone and documenting Android's built-in "Large" button setting).
- **Jury Talking Point:** "Instead of cluttering an older user's screen with yet another floating widget, Showhow uses Android's own native Accessibility button with our custom high-contrast icon — zero duplicate buttons, zero overlay hacks, and literally zero bytes stored on disk."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/ShowhowService.kt`, `android/app/src/main/res/drawable/ic_launcher_foreground.xml`, `ic_launcher_background.xml`, `android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`, `AndroidManifest.xml`, `MainActivity.kt`, `strings.xml`.

## DEC-012 — Two-Window Overlay (Non-Touchable Guide + Touchable Control Pill) with Origin Calibration *(Superseded by DEC-020)*
- **Date:** 2026-12-09
- **Category:** Accessibility / User Flow
- **Status:** Superseded by DEC-020 (removed floating touchable Stop/Done pill to eliminate screen clutter; kept single non-touchable guide window with origin calibration).
- **Decision:** Render guidance using two separate `TYPE_ACCESSIBILITY_OVERLAY` plain-View windows: (1) a full-screen, non-touchable (`FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE`) Guide window for the pulsing yellow/black ring and hint card, which subtracts `getLocationOnScreen` from every `Rect4` so coordinates align pixel-exactly across OEM notches/status bars, and (2) a small touchable (`FLAG_NOT_FOCUSABLE`) Control Pill (≥56 dp tall) with **रोकें (Stop)** and, on the last step, **हो गया (Done)**, automatically moving to the top edge when the ring is in the bottom third.
- **Why:** A single touchable full-screen window would intercept taps meant for the app underneath, violating Showhow's core rule that the user always taps the real UI. Splitting into a pass-through guide window and a tiny docked control pill guarantees zero tap interception while keeping Stop/Done always reachable. Subtracting `getLocationOnScreen` prevents OEM status-bar/cutout offsets from misaligning the ring (CHG-004).
- **Jury Talking Point:** "Our highlight overlay is physically incapable of blocking or intercepting a single tap — the ring lives in a non-touchable pass-through window, while only a small Stop button is touchable and automatically dodges out of the way of the target."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/Overlay.kt`, `android/app/src/main/java/app/showhow/ShowhowService.kt`.

## DEC-013 — Plain-Kotlin `ScreenSnapshot` as the Only Screen Model (with Self-Package Filtering)
- **Date:** 2026-12-09
- **Category:** Architecture / Privacy & Masking
- **Decision:** On each settled screen (150 ms debounce), `ShowhowService` copies `rootInActiveWindow` into an immutable, plain-Kotlin `ScreenSnapshot` (using `Rect4`, depth cap 50, element cap 600, nulling `text`/`desc` on `password == true` nodes at copy time) and immediately recycles all `AccessibilityNodeInfo` objects. Events and windows belonging to `app.showhow` are ignored.
- **Why:** Holding `AccessibilityNodeInfo` across events leaks native memory and ties all logic to Android APIs. Copying into a pure-Kotlin snapshot strips password content at the earliest possible boundary, prevents overlay/sheet self-event feedback loops (CHG-002), and allows the matcher, step engine, and sanitizer to run in fast JVM unit tests with zero Android mocking.
- **Jury Talking Point:** "Raw Android accessibility nodes never leave our service — they're immediately copied into a plain in-memory snapshot with passwords stripped at copy time, which lets us run comprehensive privacy and navigation tests on the JVM in milliseconds."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/ScreenSnapshot.kt`, `android/app/src/main/java/app/showhow/ShowhowService.kt`.

## DEC-014 — Clean `StepSource` Seam for Tier-1 Flows and Tier-2 AI Planner
- **Date:** 2026-12-09
- **Category:** Architecture
- **Decision:** Decouple step execution (`StepEngine`) from step decisioning via a pure-Kotlin `StepSource` interface returning a sealed `StepDecision` (`Show`, `NotFound`, `OffPath`, `Blocked`, `Done`) and accepting pure-Kotlin `UiInteraction` events for `completeOn: "interaction"`. `JsonFlowSource` (tier 1) is the sole implementation in Spec 01.
- **Why:** Keeping the engine agnostic to whether decisions come from local JSON flows (tier 1) or a remote AI planner (tier 2, Spec 02) ensures we can add AI guidance later with zero changes to `StepEngine` or `Overlay`. Using `UiInteraction` also avoids false completion on background `TYPE_WINDOW_CONTENT_CHANGED` redraws (CHG-003).
- **Jury Talking Point:** "Our step engine doesn't know or care whether the next step comes from a verified offline JSON flow or an AI planner — both plug into the exact same pure-Kotlin `StepSource` interface."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/StepSource.kt`, `android/app/src/main/java/app/showhow/StepEngine.kt`, `android/app/src/main/java/app/showhow/JsonFlowSource.kt`.

## DEC-015 — Stateless Re-Sync as Navigation and Recovery (with Package-Transition Guard)
- **Date:** 2026-12-09
- **Category:** Architecture / User Flow
- **Decision:** Drive flow progression and wrong-tap recovery purely by re-syncing each settled `ScreenSnapshot` against the flow (checking blocked apps → forward steps → wildcard-to-concrete package transition → current step → backward steps → off-path → not-found), always gating candidates on `screen.package` and optional `screen.anchor`.
- **Why:** Tap-by-tap state machines break immediately when an older user skips a step, presses Back, or gets interrupted by a notification. Re-syncing against what is actually on screen handles forward skips, Back navigation, and recovery with one simple, deterministic algorithm. Advancing automatically when entering a concrete package from a `"*"` launcher step prevents the `"Settings"` toolbar header from trapping step 0 (CHG-001).
- **Jury Talking Point:** "Instead of a brittle tap-by-tap state machine, Showhow re-syncs to whatever screen is actually in front of the user — so skipping ahead, pressing Back, or taking a wrong turn all recover automatically."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/JsonFlowSource.kt`, `android/app/src/main/java/app/showhow/StepEngine.kt`.

## DEC-016 — On-Device Sanitizer Rules & Accepted Name-Detection Limitation
- **Date:** 2026-12-09
- **Category:** Privacy & Masking / Security
- **Decision:** Implement an on-device `Sanitizer` (not yet connected to any network in Spec 01) that: (1) rejects blocklisted apps, (2) keeps only visible clickable elements, (3) drops password nodes and clickable containers wrapping password nodes, (4) sorts in reading order for deterministic numbering, (5) replaces scrollable-item labels in personal-content apps with `<ITEM_1>..`, (6) masks emails/UPI handles (`\S+@\S+`), URLs, `+91` phones, and 4+ digit runs, (7) replaces labels >40 chars with `<TEXT_n>`, (8) maps class names to generic roles, and (9) keeps `localMap` (`n -> UiElement.id`) strictly on-device.
- **Why:** Prepares a privacy-by-design contract before any tier-2 cloud planner is introduced, including India-specific UPI handles (CHG-005). **Accepted limitation:** rule-based name detection cannot reliably spot a person's name displayed outside known personal-content apps (e.g., a contact name shown in a non-messaging app); we intentionally avoid on-device NLP complexity here and document this gap transparently.
- **Jury Talking Point:** "Before a single byte ever touches a cloud model in future milestones, our on-device sanitizer strips passwords, blocks banking apps, masks Indian phone numbers and UPI IDs, and replaces personal chat/contact lists with anonymous placeholders — verified by an automated PII leak test in CI."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/sanitizer/Sanitizer.kt`, `android/app/src/main/java/app/showhow/sanitizer/AppLists.kt`, `android/app/src/test/java/app/showhow/SanitizerTest.kt`.

## DEC-017 — Blocked Apps Receive Zero Guidance (Not Just Zero Cloud)
- **Date:** 2026-12-09
- **Category:** Security / Privacy & Masking
- **Decision:** Share one `BLOCKED_PACKAGES` constant set (UPI/banking/wallets, password managers, system package installer) between both the `Sanitizer` and `StepEngine`. Whenever a blocked app is in the foreground, Showhow shows only the blocked notice (`"इस ऐप में Showhow मदद नहीं करता"`) and draws no ring.
- **Why:** Even offline tier-1 guidance should never overlay rings inside banking, UPI, or system-installer screens (tapjacking/social-engineering hygiene and user peace of mind). Package IDs are verified rather than guessed.
- **Jury Talking Point:** "Showhow doesn't just keep banking and UPI apps off the cloud — it refuses to guide or overlay rings inside them at all, sharing a single blocklist across both the offline engine and the sanitizer."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/sanitizer/AppLists.kt`, `android/app/src/main/java/app/showhow/JsonFlowSource.kt`.

## DEC-018 — `kotlinx-serialization-json` Dependency Exception
- **Date:** 2026-12-09
- **Category:** Architecture
- **Decision:** Add `org.jetbrains.kotlinx:kotlinx-serialization-json` (and the official Kotlin serialization compiler plugin) as the sole new Android dependency in Spec 01.
- **Why:** Android's built-in `org.json` is stubbed out in standard JVM unit tests (`testDebugUnitTest`). `kotlinx-serialization-json` is an official JetBrains Kotlin library with zero reflection overhead, type-safe flow parsing, and full JVM testability for both flow JSON and `SanitizedScreen` serialization.
- **Jury Talking Point:** "We kept our dependency footprint minimal, adding only JetBrains' official `kotlinx-serialization-json` so both our JSON flows and sanitizer leak tests run natively on the JVM."
- **Implementation Anchor:** `android/gradle/libs.versions.toml`, `android/app/build.gradle.kts`.

## DEC-019 — Read-Only `flagRetrieveInteractiveWindows` to Ring the System Back Button on `OffPath`
- **Date:** 2026-12-09
- **Category:** Accessibility / User Flow
- **Decision:** Add the read-only `flagRetrieveInteractiveWindows` flag to `accessibility_service_config.xml` and `<queries>` for `CATEGORY_HOME` in `AndroidManifest.xml` so `ShowhowService` can (1) accurately resolve the device's default launcher on Android 11+ and (2) locate the system navigation bar's real Back button (`:id/back`) on `StepDecision.OffPath` and highlight it visually.
- **Why:** Real-device testing on Pixel 9a showed that telling an older user *"Press Back"* without pointing to the Back button still leaves them stuck, and hardcoding bottom-left coordinates breaks on Samsung (right-hand Back) and gesture navigation. `flagRetrieveInteractiveWindows` is strictly read-only (no gestures, no screenshots, no new permissions).
- **Jury Talking Point:** "When a user accidentally wanders into another app, Showhow doesn't just say 'Press Back'—it reads the system nav bar in read-only mode and rings the exact Back button whether it's on the left on a Pixel or on the right on a Samsung."
- **Implementation Anchor:** `android/app/src/main/res/xml/accessibility_service_config.xml`, `android/app/src/main/AndroidManifest.xml`, `android/app/src/main/java/app/showhow/ShowhowService.kt` (`findSystemBackBounds`, `resolveHomePackage`).

## DEC-020 — Single Non-Touchable Overlay Window (Remove Floating Stop/Done Pill; Auto-Complete Only)
- **Date:** 2026-12-09
- **Category:** Accessibility / User Flow
- **Decision:** Remove the floating touchable Stop/Done control pill completely, leaving only a single full-screen, non-touchable (`FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE`) `TYPE_ACCESSIBILITY_OVERLAY` window for the pulsing ring and hint card. Tasks complete automatically when the goal interaction is executed, and an active session can still be cancelled cleanly via a **रोकें (Stop)** button inside `ListenSheetActivity` (opened by the Accessibility button or Volume Down ×3).
- **Why:** Real-device testing on Pixel 9a showed that a hovering Stop pill clutters the screen and competes visually with the app underneath (and duplicates the native Accessibility shortcut). Relying on automatic goal completion plus sheet-based Stop keeps the screen clean while preserving 100% pass-through tapping.
- **Jury Talking Point:** "Showhow draws zero floating buttons over your apps—just one completely non-touchable highlight ring and hint card that finishes automatically the moment you complete the task."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/Overlay.kt`, `android/app/src/main/java/app/showhow/ShowhowService.kt` (`isSessionActive`), `android/app/src/main/java/app/showhow/ListenSheetActivity.kt`.

## DEC-021 — Non-Serializable Sanitizer Audit Trail (`AuditEntry`)
- **Date:** 2026-12-10
- **Category:** Privacy & Masking / Architecture
- **Decision:** Add `Sanitizer.sanitizeWithAudit(screen)` returning `AuditedResult(result, audit: List<AuditEntry>)` covering every element in the snapshot (`seen = kept + masked + dropped`). `AuditEntry` holds raw screen text and masked span ranges in memory, is explicitly **not** `@Serializable`, and must never be passed to any network-layer type. `Sanitizer.sanitize()` delegates directly to `sanitizeWithAudit()`.
- **Why:** Users and developers need element-by-element proof of what was kept, masked, or dropped and which rule fired, without risking accidental serialization of raw screen text to future cloud layers.
- **Jury Talking Point:** "Every decision our sanitizer makes leaves an in-memory receipt showing the exact rule that ran—and that receipt is non-serializable by type so raw screen text can never accidentally cross the network boundary."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/sanitizer/Audit.kt`, `android/app/src/main/java/app/showhow/sanitizer/Sanitizer.kt`.

## DEC-022 — Screen-Level Blocks (`BLOCKED_SCREENS`) Shared Across Sanitizer and StepEngine
- **Date:** 2026-12-10
- **Category:** Security / Privacy & Masking
- **Decision:** Add `AppLists.BLOCKED_SCREENS` (`ScreenBlock(packageName, anchor: ElementMatcher, reason)`) and a single shared `AppLists.blockReason(screen)` helper used by both `Sanitizer` and `JsonFlowSource`. Leave the initial DigiLocker document-viewer rule commented out with `NEEDS CLARIFICATION` until its package ID and `SHOWHOW_TREE` anchor are confirmed on device.
- **Why:** Some apps (such as DigiLocker) are safe to navigate up to a document list, but must be blocked once a sensitive document is open. Sharing one helper prevents the sanitizer and offline step engine from ever disagreeing.
- **Jury Talking Point:** "Showhow can block not just entire banking apps, but individual sensitive screens—like a DigiLocker document viewer—using the exact same check in both our guide engine and sanitizer."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/sanitizer/AppLists.kt`, `android/app/src/main/java/app/showhow/JsonFlowSource.kt`, `android/app/src/main/java/app/showhow/sanitizer/Sanitizer.kt`.

## DEC-023 — Release-Shipping "What Showhow Sends" Transparency UI & "Check This Screen"
- **Date:** 2026-12-10
- **Category:** User Flow / Privacy & Masking
- **Decision:** Ship `SendsActivity` in all builds (including release), backed by an in-memory ring buffer (`SendLog`, max 20 entries, cleared when the service stops), plus a **"यह स्क्रीन जाँचें / Check this screen"** button on `ListenSheetActivity` that closes the sheet, snapshots the underlying app, and opens `SendsActivity` on that entry. The Copy button copies only `payloadJson` (never raw text).
- **Why:** Trust with older users, families, and judges requires live on-phone proof of what Showhow sees and redacts—even before any network layer exists.
- **Jury Talking Point:** "Anyone can tap 'Check this screen' over WhatsApp or Settings right on the phone and see the exact cleaned JSON side-by-side with what was hidden—and the Copy button only ever copies the cleaned payload."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/SendsActivity.kt`, `android/app/src/main/java/app/showhow/sanitizer/SendLog.kt`, `android/app/src/main/java/app/showhow/ListenSheetActivity.kt`, `android/app/src/main/java/app/showhow/ShowhowService.kt`.

## DEC-024 — Debug-Only Logcat-Chunk Trajectory Capture (Preserving Zero Bytes on Disk)
- **Date:** 2026-12-10
- **Category:** Privacy & Masking / Data Storage
- **Decision:** In debug builds only (`BuildConfig.DEBUG` + R8 log stripping), "Record task" emits `meta`, `screen`, and `click` records as gzip+base64 chunks (`<= 3000` chars) to `SHOWHOW_CAPTURE` logcat, reassembled over USB by `evals/tools/pull_captures.py` into `evals/fixtures/private/`.
- **Why:** Collecting real screen trajectories for evals without writing a single byte to phone storage preserves DEC-003/DEC-011's zero-bytes-on-disk guarantee and ensures release builds contain zero capture code.
- **Jury Talking Point:** "Even our developer recording tool writes zero files to the phone—it streams compressed chunks over USB debug logcat and is stripped completely from release builds."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/CaptureLog.kt`, `android/app/src/main/java/app/showhow/ShowhowService.kt`, `evals/tools/pull_captures.py`.

## DEC-025 — Fail-Closed Canary Leak Scan in `:app:sanitizerReport`
- **Date:** 2026-12-10
- **Category:** Privacy & Masking / Architecture
- **Decision:** Run `./gradlew :app:sanitizerReport` on the JVM using the real Kotlin `Sanitizer` over `evals/fixtures/{private,public}`, checking `*.expect.json` assertions and scanning every `*.sanitized.json` against `evals/fixtures/private/canaries.txt` (case-insensitive, normalized phone digits, and 4+ char name tokens). Any unexpected leak or canary hit fails the task with a non-zero exit (never allowlisted).
- **Why:** Porting the sanitizer to Python would create drift, and allowlisting canary hits hides real leaks. Running the actual Kotlin sanitizer and failing closed makes every leak visible before Spec 03 enables network calls.
- **Jury Talking Point:** "Our leak check runs the exact same Kotlin sanitizer code that ships on the phone against the developer's own real secrets—and fails the build if even a single digit or 4-letter name token slips through."
- **Implementation Anchor:** `android/app/build.gradle.kts`, `android/app/src/test/java/app/showhow/SanitizerReportRunner.kt`, `.github/workflows/ci.yml`.

## DEC-026 — Coordinate-Based Screen Wireframe in "What Showhow Sends" (Zero Pixels Captured)
- **Date:** 2026-12-10
- **Category:** Privacy & Masking / User Flow
- **Decision:** Add a 3rd **"लेआउट / Layout"** tab to `SendsActivity` that renders a scaled 2D wireframe of the underlying screen using `AuditEntry.bounds` (`Rect4`), showing kept elements in green, masked items (`<ITEM_1>`, `<NUMBER>`, etc.) as blurred amber blocks (with a raw/blur toggle), and optional dropped outlines—without ever calling `takeScreenshot()` or capturing pixels. Also keep `<ITEM_n>` opaque to the cloud planner (human-in-the-loop contact selection, with optional on-device matching deferred to Spec 03+).
- **Why:** Real-device testing on Pixel 9a showed that a flat JSON/text list of `<ITEM_1>..<ITEM_n>` makes it harder to visualize what Showhow redacted on a real WhatsApp screen. Using existing accessibility `Rect4` bounds gives an instant visual "screen with blurred names" proof while preserving our zero-screenshot, zero-pixel privacy model.
- **Jury Talking Point:** "Showhow can visually show you the exact WhatsApp screen with every contact row blurred out—without ever taking a screenshot or touching a single pixel."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/sanitizer/Audit.kt` (`bounds`), `android/app/src/main/java/app/showhow/SendsActivity.kt` (`LayoutWireframeTab`).

## DEC-027 — Opening `INTERNET` Behind the Single `Egress` Choke Point (Supersedes CI `INTERNET` Ban)
- **Date:** 2026-12-10
- **Category:** Security / Architecture
- **Decision:** Add `android.permission.INTERNET` to `AndroidManifest.xml` with `network_security_config.xml` restricting cleartext traffic strictly to `127.0.0.1` and `localhost`, remove `INTERNET` from the CI ban list, and replace it with a CI check failing if `HttpURLConnection`, `java.net.URL(`, `Socket`, or `openConnection` appears anywhere outside `android/app/src/main/java/app/showhow/net/`.
- **Why:** Spec 03 introduces model-assisted planning over HTTP, which requires `INTERNET`. Replacing the blanket `INTERNET` ban with a directory-scoped network API check guarantees no future feature or accidental helper can bypass the sanitized egress path.
- **Jury Talking Point:** "Opening the internet didn't open a backdoor: our CI build fails if any network call is written anywhere outside one single file (`net/Egress.kt`), and cleartext HTTP is locked strictly to localhost over USB."
- **Implementation Anchor:** `android/app/src/main/AndroidManifest.xml`, `android/app/src/main/res/xml/network_security_config.xml`, `android/app/src/main/java/app/showhow/net/Egress.kt`, `.github/workflows/ci.yml`.

## DEC-028 — Compile-Time Typed Egress as the Privacy Guarantee
- **Date:** 2026-12-10
- **Category:** Privacy & Masking / Security
- **Decision:** `Egress.sendIntent` and `Egress.sendStep` accept only strictly typed sanitized models (`IntentRequest(maskedText, flows)` and `StepRequest(goal, history, SanitizedScreen)`), with zero overloads accepting `ScreenSnapshot`, `AuditEntry`, or arbitrary strings, and every call is automatically logged in `SendLog` (`Destination.SERVER` or `Destination.ON_DEVICE`).
- **Why:** Relying on callers to remember to sanitize before sending is error-prone. Enforcing sanitized types at the compiler boundary makes it impossible to pass a raw `ScreenSnapshot` or `AuditEntry` into `Egress`.
- **Jury Talking Point:** "In Showhow, leaking raw screen text to the internet isn't just against policy—it's a compile error. Our network layer literally cannot accept an unsanitized screen."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/net/Egress.kt`, `android/app/src/main/java/app/showhow/sanitizer/SendLog.kt`.

## DEC-029 — Thin Python Server as Key Holder and OpenAI-Compatible Model Switch
- **Date:** 2026-12-10
- **Category:** Security / Architecture
- **Decision:** Keep all cloud API keys (`GEMINI_API_KEY`, `SARVAM_API_KEY`, `OPENROUTER_API_KEY`) strictly in server environment variables, route every provider (`gemini`, `sarvam`, `openrouter`, `ollama`) through one `openai` Python client path configured by `server/providers.toml`, validate every reply against `jsonschema` with at most one repair retry, and never log request or response bodies.
- **Why:** Shipping API keys in an APK leaks them immediately, and integrating separate SDKs per provider duplicates validation and error handling. A single OpenAI-compatible path with `providers.toml` lets us swap Indian-language, cloud, and local models with zero app changes.
- **Jury Talking Point:** "API keys never touch the phone, the server never logs a single user screen or message body, and we can switch between Gemini, Sarvam, OpenRouter, and local Ollama from one config file."
- **Implementation Anchor:** `server/providers.toml`, `server/app/config.py`, `server/app/planner.py`, `server/app/main.py`, `server/tests/test_server.py`.

## DEC-030 — Single-Source Shared Planner Contract (`/planner`)
- **Date:** 2026-12-10
- **Category:** Architecture
- **Decision:** Maintain `intent.prompt.md`, `intent.schema.json`, `step.prompt.md`, and `step.schema.json` (`"contractVersion": 1`) in `/planner`, mounted read-only into the server container (`/planner`), into Android APK assets (excluding `README.md` via `ignoreAssetsPattern`), and loaded directly by `/evals`.
- **Why:** Duplicating prompts or JSON schemas across Android, Python server, and evals causes silent drift. Mounting one folder guarantees that every runtime and eval validates the exact same schema and prompt rules.
- **Jury Talking Point:** "The Android app, the server, and our evaluation suite all read the exact same prompt and JSON schema files from one folder—zero drift."
- **Implementation Anchor:** `planner/intent.prompt.md`, `planner/intent.schema.json`, `planner/step.prompt.md`, `planner/step.schema.json`, `server/docker-compose.yml`, `android/app/build.gradle.kts`.

## DEC-031 — App-Side Resilience Chain, Circuit Breaker, and Confidence Floor
- **Date:** 2026-12-10
- **Category:** Architecture / User Flow
- **Decision:** Wrap every model call in `Resilient` with client timeouts (provider timeout + 1s; intent 5s, step 6s), ordered fallback (`selected → server:auto → on-device` skipping duplicates), a 2-failure session circuit breaker, a `0.5` confidence floor (`unclear`/`unsure`), and ring preservation on failure/wait.
- **Why:** Older users should never see HTTP error dialogs or watch their highlight ring disappear mid-task when mobile networks hiccup. Degrading gracefully to plain-language "try scrolling" or keeping the existing ring keeps guidance calm and predictable.
- **Jury Talking Point:** "Even if you unplug the server mid-session, Showhow never crashes or wipes the ring on screen—it fails over automatically and degrades calmly to plain-language guidance."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/model/Resilient.kt`, `android/app/src/main/java/app/showhow/Overlay.kt`.

## DEC-032 — Offline-First Intent Routing (Mask → Local Refusal → Local Flow → Model)
- **Date:** 2026-12-10
- **Category:** Privacy & Masking / User Flow
- **Decision:** Route every user query through `IntentRouter` in strict order: (1) mask PII via `Sanitizer.maskUserText`, (2) instant offline refusal on OTP/PIN/password/CVV/UPI/payment/agentic keywords, (3) instant offline bundled flow match (full phrase or ≥70% meaningful token overlap), and (4) only then call the model.
- **Why:** Sensitive requests (like asking about an OTP) and common tasks (like making text bigger) should never incur latency or leave the phone at all. Masking before any check ensures raw digits or UPI IDs never cross the wire even for open goals.
- **Jury Talking Point:** "Ask for an OTP or 'font bada karna hai' and Showhow responds instantly with zero bytes sent over the internet—only genuinely new requests ever reach a model, and only after PII masking."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/IntentRouter.kt`, `android/app/src/main/java/app/showhow/sanitizer/Sanitizer.kt` (`maskUserText`).

## DEC-033 — Additive `StepDecision.Say` for Refusals and Session Limits
- **Date:** 2026-12-10
- **Category:** Architecture / User Flow
- **Decision:** Add `StepDecision.Say(hint: Hint, endsSession: Boolean)` to `StepSource.kt` so `PlannerSource` can deliver bilingual refusal messages or session-limit notices (15 steps or 3 consecutive `unsure` results) and cleanly terminate the session in `StepEngine` and `ShowhowService`.
- **Why:** Reusing `NotFound` or `Done` for refusals and step caps would conflate normal completion with safety refusals or bailouts. One additive sealed variant keeps `StepEngine` minimal and pure.
- **Jury Talking Point:** "Safety refusals and step limits are first-class engine outcomes that cleanly stop the session and explain why in plain Hindi and English."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/StepSource.kt`, `android/app/src/main/java/app/showhow/StepEngine.kt`, `android/app/src/main/java/app/showhow/PlannerSource.kt`.

## DEC-034 — `kotlinx-coroutines-android` Dependency & Part B Deferral of LiteRT-LM
- **Date:** 2026-12-10
- **Category:** Architecture
- **Decision:** Add `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1` (and `kotlinx-coroutines-test` for JVM unit tests) for structured async cancellation in `PlannerSource`, `Resilient`, and `ListenSheetActivity`. Keep `OnDeviceBackend` behind the `ModelBackend` interface marked unavailable in Part A until LiteRT-LM runtime & Pixel 9a Gemma model integration is verified in Part B.
- **Why:** `PlannerSource` needs reliable cancellation of stale in-flight requests, 600 ms "Looking…" delays, and client timeouts without callback spaghetti. Decoupling Part B (`OnDeviceBackend`) ensures the entire server + app model layer ships green without being blocked by on-device model runtime constraints.
- **Implementation Anchor:** `android/gradle/libs.versions.toml`, `android/app/build.gradle.kts`, `android/app/src/main/java/app/showhow/model/OnDeviceBackend.kt`.

## DEC-035 — Universal Android Principles + Non-PII Brand/OS Metadata (Passive OEM Navigation Graph on Roadmap)
- **Date:** 2026-12-11
- **Category:** Architecture / User Flow / Privacy & Masking
- **Decision:** Pass only non-PII brand and OS version (`device`, e.g., `"Google / Android 16"` from `Build.MANUFACTURER` and `Build.VERSION.RELEASE` — no serial numbers, device IDs, or user info) in `StepRequest`, paired with three universal Android navigation rules in `planner/step.prompt.md` (parent-category matching across OEMs, Quick Settings / App Drawer gestures from the home screen, and `"Search settings"` fallback). Defer a **Passive OEM Navigation Graph** (which learns anonymous system-menu edges as users naturally navigate, without any onboarding crawl or auto-tapping) to the post-hackathon roadmap.
- **Why:** Android's sandbox does not expose unopened screens, and Showhow's read-only boundary forbids crawling Settings automatically during onboarding. Asking first-time smartphone users to manually crawl 15 menus during onboarding would cause severe drop-off. Passing generic brand/OS + universal Android principles works on Day 1 across Pixel, Samsung, Xiaomi, OnePlus, Vivo, and Oppo with zero onboarding friction.
- **Jury Talking Point:** "Showhow generalizes across Samsung, Xiaomi, and Pixel without hardcoding menus or forcing an onboarding crawl: we combine the non-personal phone brand and Android version with universal Android navigation principles today, and passively learn OEM menu graphs as users complete tasks in Phase 2."
- **Implementation Anchor:** `planner/step.prompt.md`, `android/app/src/main/java/app/showhow/net/Egress.kt` (`StepRequest.device`), `android/app/src/main/java/app/showhow/PlannerSource.kt`, `server/app/main.py`, `server/app/planner.py`.

## DEC-036 — Persisted Body-Free Server Telemetry + Strictly Off-by-Default Local `SHOWHOW_DEV_TRACE`
- **Date:** 2026-12-11
- **Category:** Privacy & Masking / Security
- **Decision:** Persist body-free server telemetry (`timestamp`, `endpoint`, `provider`, `model`, `latency_ms`, `tokens`, `valid`, `error`) to a gitignored `server/logs/telemetry.log`. Keep request/response body logging strictly OFF by default across stdout, CI, and production; allow an explicit local developer opt-in (`SHOWHOW_DEV_TRACE=1` in local `.env`) that writes sanitized request/response JSON to gitignored `server/logs/dev_trace.jsonl` during local prompt tuning only.
- **Why:** Practice runs and demo benchmarking benefit from persisted latency/provider telemetry, and prompt tuning occasionally needs full sanitized traces — without compromising the default zero-body-logging guarantee enforced by CI (`test_valid_intent_and_no_body_logged`).
- **Jury Talking Point:** "By default, our server persists only anonymous latency and token telemetry—zero request or response bodies ever touch disk or stdout; full sanitized traces exist only behind an explicit, gitignored local dev flag."
- **Implementation Anchor:** `server/app/planner.py` (`_record_call_logs`), `server/docker-compose.yml`, `server/.env.example`, `.gitignore` (`server/logs/`).

## DEC-037 — Session-Scoped Live Call Mode with Barge-In (No Background Wake Words) *(Floating Call Bar Superseded by DEC-056)*
- **Date:** 2026-12-11
- **Category:** User Flow / Privacy & Masking / Accessibility
- **Decision:** Start voice capture via explicit user tap on the mic (no wake words or background listening when idle). Once a guided session is active and `RECORD_AUDIO` is granted, keep a Boloma-style **Live Call Mode** active with a visible floating call bar (`सुन रहा हूँ…` / `Mute` / `Repeat` / `Stop`), hardware Acoustic Echo Cancellation (`VOICE_COMMUNICATION`), sustained-speech **barge-in** that immediately interrupts TTS, and **automatic mic pause** whenever the user enters a `Blocked` (banking/UPI/password) app. An in-memory main-screen toggle lets users turn Live Call Mode off to revert to strict push-to-talk. *(Floating call bar UI removed in DEC-056; Live Call Mode, barge-in, and auto-pause remain active.)*
- **Why:** First-time smartphone users naturally ask follow-up questions or say "stop" / "repeat" mid-task rather than repeatedly hunting for a sheet button — making guidance feel like a calm phone call with a family member. Scoping the live mic strictly to active sessions with a visible call bar, one-tap mute, and automatic pause on sensitive apps preserves full transparency and privacy (zero background listening).
- **Jury Talking Point:** "Showhow feels like a live phone call while it guides you—you can interrupt or ask a follow-up mid-step—yet it never listens in the background when idle, shows a live call bar with one-tap mute, and automatically mutes the mic the instant you open a banking or password screen."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/voice/Recorder.kt` (`CallMicLoop`), `android/app/src/main/java/app/showhow/ShowhowService.kt`, `android/app/src/main/java/app/showhow/Overlay.kt` (`CallBarState`).

## DEC-038 — RAM-Only Audio Buffers & Zero Server Audio/Transcript Retention
- **Date:** 2026-12-11
- **Category:** Privacy & Masking / Data Storage
- **Decision:** Hold all recorded PCM and encoded WAV bytes strictly in RAM, overwrite buffers with zeros (`fill(0)`) in `finally` blocks as soon as transcription returns or fails, and enforce a 1 MiB cap + zero body/transcript/audio logging on `POST /v1/stt`.
- **Why:** Voice recordings can carry ambient family conversations or accidental PII. Never writing audio to temp files on the phone or disk/logs on the server preserves Showhow's zero-persistence guarantee.
- **Jury Talking Point:** "Your voice never touches disk on the phone or on our server—audio lives only in RAM for the few seconds of transcription and is wiped immediately afterward."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/voice/PcmWav.kt`, `android/app/src/main/java/app/showhow/voice/Recorder.kt`, `server/app/voice.py`, `server/tests/test_server.py` (`test_stt_valid_and_no_audio_or_transcript_logged`).

## DEC-039 — On-Device Android TTS as Default Spoken Guidance *(Superseded by DEC-046)*
- **Date:** 2026-12-11
- **Category:** Architecture / Accessibility
- **Decision:** Use on-device `AndroidTts` (`USAGE_ASSISTANCE_ACCESSIBILITY` stream, Hindi at `0.85x` speech rate, falling back to English with a one-line Hindi voice-pack install note) as the default `Speaker`, guarded by `SpeakDeduper` so hints speak only when the step or effective message changes. Defer optional `ServerTts` (Part B) until on-device Hindi quality is evaluated on the Pixel 9a.
- **Why:** On-device TTS has near-zero latency, works offline (airplane mode), avoids extra server hops/costs on every step, and uses the accessibility audio stream so hints remain audible over the app underneath.
- **Jury Talking Point:** "Spoken guidance runs right on the phone in slower, clear Hindi over the accessibility audio stream—instant, private, and working even in airplane mode."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/voice/Speaker.kt`, `android/app/src/main/java/app/showhow/ShowhowService.kt`, `android/app/src/main/java/app/showhow/MainActivity.kt`.

## DEC-040 — STT Fallback Order: Server (Sarvam `saaras:v4` Code-Mix) → On-Device Android
- **Date:** 2026-12-11
- **Category:** Architecture / User Flow
- **Decision:** Default STT to `ServerStt` (`server:sarvam`, `saaras:v4` with `mode="codemix"` and `language_code="unknown"`, 8 s timeout), automatically falling back to `OnDeviceStt` (`ondevice:android` via `createOnDeviceSpeechRecognizer` + in-memory `ParcelFileDescriptor` pipe on API 33+, never silently falling back to cloud Google STT) on error or timeout. Expose an in-memory debug picker row for comparing both backends.
- **Why:** Indian users naturally mix Hindi and English in the same sentence ("Settings mein wifi chalu karna hai"), where Sarvam `saaras:v4` codemix excels; falling back to strictly on-device recognition preserves resilience on flaky networks and offline demos without violating data-egress guarantees.
- **Jury Talking Point:** "We use Sarvam's code-mix model first so natural Hinglish works out of the box, and automatically fall back to strictly on-device Android speech recognition if the network drops."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/voice/SpeechToText.kt` (`ResilientStt`, `ServerStt`, `OnDeviceStt`), `server/providers.toml` (`[stt]`), `server/app/voice.py`.

## DEC-041 — Metadata-Only Sends Log Entries for Voice (`audio, N.N s`)
- **Date:** 2026-12-11
- **Category:** Privacy & Masking
- **Decision:** Record every `Egress.stt` upload in `SendLog` as `destination = SERVER`, `kind = "stt"`, `payloadJson = "audio, N.N s"`, plus provider, latency, and transcript character count (`"N chars"`) — never storing raw audio bytes or transcript text in `SendLog`.
- **Why:** "What Showhow sends" gives users full transparency into every network call without turning the audit log itself into a voice or transcript retention store.
- **Jury Talking Point:** "In 'What Showhow sends', voice uploads show up honestly as 'audio, 2.4 s' with provider and latency—never storing your audio or what you said."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/net/Egress.kt` (`Egress.stt`).

## DEC-042 — Eval Harness Tests Live Server HTTP Contract with Gold-History Replay
- **Date:** 2026-12-11
- **Category:** Architecture
- **Decision:** Run all provider evals (`python -m showhow_evals run`) over HTTP against the live `/v1/intent` and `/v1/step` endpoints using Python stdlib `urllib.request` (zero new dependencies) and Android-identical `FlowSummary` / `StepHistoryEntry` payloads, advancing step history with the gold step (teacher-forcing) while also reporting strict end-to-end task success, held-out app splits (`Play Store`, `YouTube`, `DigiLocker`), and two no-server baselines (`random` over 20 seeds, `keyword`). Keep fake-provider verification strictly in `evals/tests/` rather than adding test hooks to `server/providers.toml`.
- **Why:** Evaluating through the exact server HTTP boundary tests prompts, JSON schema validation, and 1-shot repair retries identically to the phone; teacher-forcing isolates per-step quality from cascading failures while strict task success keeps end-to-end reporting honest.
- **Jury Talking Point:** "Our eval harness hits the exact same server endpoints and JSON contracts the phone uses, compares every model against two dumb baselines on held-out apps we never tuned on, and pairs quality metrics directly with our Spec 02 sanitizer proof."
- **Implementation Anchor:** `evals/showhow_evals/runner.py`, `evals/showhow_evals/metrics.py`, `evals/showhow_evals/baselines.py`, `evals/tools/annotate.py`, `evals/tests/test_eval_harness.py`.

## DEC-043 — Privacy-Stripped Eval Results & CI Guardrail
- **Date:** 2026-12-11
- **Category:** Privacy & Masking / Security
- **Decision:** Strip all screen payloads, element labels, and raw/masked utterances from `evals/results/**/results.json` unconditionally (storing only case IDs, predicted `n`/actions, scores, confidence, latency, and token counts), and extend CI's privacy check to fail if any committed file under `evals/results/` contains raw payload keys (`elements`, `rawText`, `rawDesc`, `masked_text`).
- **Why:** Running evals against `--fixtures private` (real phone captures) must produce publishable score tables without any risk of private screen text leaking into committed results.
- **Jury Talking Point:** "Even when we benchmark on private real-phone recordings, our eval results store only case IDs and numeric scores—never screen text or labels—and CI blocks any accidental leak."
- **Implementation Anchor:** `evals/showhow_evals/runner.py`, `evals/tests/test_eval_harness.py` (`test_private_fixture_content_never_written_to_results`), `.github/workflows/ci.yml`.

## DEC-044 — Persist Minimal App Preferences Locally (Zero User/Screen/Voice Data on Disk)
- **Date:** 2026-12-11
- **Category:** Data Storage / Privacy & Masking / User Flow
- **Decision:** Persist non-sensitive app preferences (`languageCode`, `onboardingCompleted`, `speakHints`, `liveCallMode`) locally in `SharedPreferences` (with `allowBackup="false"` retained), superseding the strict "zero bytes on disk" clause of DEC-011. Keep strict zero-persistence for all user data, screen trees, audio buffers, and transcripts. Still compute live permission readiness (`ShowhowService.isConnected && micGranted`) on launch so revoked permissions or OEM-killed services self-heal straight into the Permissions screen.
- **Why:** Recomputing or forgetting language and toggle preferences across restarts (especially on Android API 26–32 without `LocaleManager`) adds unnecessary friction and code complexity without meaningfully improving user privacy. Separating non-sensitive UI preferences from zero-retention user/screen/voice data is cleaner and works uniformly across all Android versions.
- **Jury Talking Point:** "Showhow stores only your app preferences locally—like your chosen language—while keeping a strict zero-persistence guarantee for everything sensitive: zero screen trees, zero audio, and zero transcripts ever touch disk."
- **Implementation Anchor:** `AGENTS.md`, `docs/spec-06-onboarding.md`, `android/app/src/main/java/app/showhow/Prefs.kt` (planned).

## DEC-045 — Warm Ivory, Deep Indigo & Teal Accessible Palette (App-Wide + Overlay)
- **Date:** 2026-12-11
- **Category:** Accessibility / User Flow
- **Decision:** Replace the yellow-and-black color scheme across all app screens (`SetupActivity`, `MainActivity`, `ListenSheetActivity`, `SendsActivity`) and the accessibility overlay (`Overlay.kt`) with a Warm Ivory (`#FAF9F6`), Deep Indigo (`#3730A3` / `#1E293B`), and Teal (`#0D9488` / `#14B8A6`) palette maintaining WCAG AAA contrast (≥ 7:1). The overlay highlight ring uses Teal with a white + dark double outline so it stands out over both light and dark third-party apps.
- **Why:** Full-screen yellow-on-black feels harsh and alarmist (like hazard signage) during onboarding and live demos. Warm Ivory + Deep Indigo + Teal preserves high-contrast readability for older eyes while looking calm, modern, and trustworthy on camera.
- **Jury Talking Point:** "We designed the entire experience—from onboarding to the live highlight ring—around a calm, WCAG AAA high-contrast Ivory, Indigo, and Teal palette that's effortless for older eyes without feeling like a warning sign."
- **Implementation Anchor:** `docs/spec-06-onboarding.md`, `android/app/src/main/java/app/showhow/Overlay.kt`, `SetupActivity.kt` (planned).

## DEC-046 — 11-Language Sarvam Multi-Lingual Stack (STT, Planner LLM & Bulbul TTS with On-Device Fallback)
- **Date:** 2026-12-11
- **Category:** Architecture / Accessibility / User Flow
- **Decision:** Expand Showhow from Hindi/English to all 11 Sarvam-supported Indian languages (`en-IN`, `hi-IN`, `ta-IN`, `te-IN`, `kn-IN`, `ml-IN`, `bn-IN`, `mr-IN`, `gu-IN`, `pa-IN`, `od-IN`). Pass the user's chosen language across STT (`saaras:v4`), planner/intent LLM (`sarvam-105b-conversations`), localized UI strings, and spoken guidance via Sarvam Bulbul TTS (`POST /v1/tts`), with automatic fallback to on-device `AndroidTts` when offline or on error/timeout (superseding DEC-039's on-device-only default). Show single-language hint cards in the user's chosen language.
- **Why:** India's older smartphone users span many regional languages where on-device Android TTS quality varies widely or requires manual voice-pack downloads. Since Showhow's server already runs Sarvam for STT and LLM, adding Sarvam Bulbul TTS unlocks natural Indian voices across all 11 languages out of the box while retaining offline resilience via Android TTS.
- **Jury Talking Point:** "Powered end-to-end by Sarvam—speech recognition, guidance planning, and natural Bulbul voice synthesis—Showhow speaks and guides elders in 11 Indian languages out of the box, with automatic on-device voice fallback if the network drops."
- **Implementation Anchor:** `docs/spec-06-onboarding.md`, `server/app/voice.py`, `server/app/planner.py`, `android/app/src/main/java/app/showhow/voice/Speaker.kt`.

## DEC-047 — Cloud Run HTTPS Hosting (`asia-south1`) & WIF GitHub Actions CI/CD
- **Date:** 2026-12-12
- **Category:** Architecture / Security / User Flow
- **Decision:** Deploy the thin FastAPI server to Google Cloud Run (`showhow-server` in `asia-south1`, `https://showhow-server-638554012934.asia-south1.run.app`) using a root `Dockerfile` + `.gcloudignore` that bundles `server/` and `/planner` while keeping `server/Dockerfile` intact for local Compose. Inject `SARVAM_API_KEY` and `GEMINI_API_KEY` from GCP Secret Manager (zero keys in repo or APK), automate deployments on push to `main` via keyless GitHub Actions Workload Identity Federation (`.github/workflows/deploy-server.yml`), and set the HTTPS URL as Android's default `SERVER_BASE_URL` (overridable via `-Pshowhow.serverBaseUrl=...`).
- **Why:** Relying on `http://127.0.0.1:8000` over USB `adb reverse` breaks live cloud STT/LLM/TTS the moment a mentor or judge holds the phone untethered. Hosting in Mumbai (`asia-south1`) minimizes India round-trip latency, Secret Manager + WIF eliminates static JSON keys, and CI/CD keeps the live server automatically synced with `server/` and `/planner` changes.
- **Jury Talking Point:** "Showhow runs untethered over HTTPS on Cloud Run in Mumbai (`asia-south1`) with keyless GitHub Actions CI/CD and Secret Manager—so API keys never touch the phone or git, and any mentor can pick up the phone and test it off-script over mobile data."
- **Implementation Anchor:** `Dockerfile`, `.gcloudignore`, `.github/workflows/deploy-server.yml`, `android/app/build.gradle.kts` (`SERVER_BASE_URL`).

## DEC-048 — In-Memory Past Actions Log, In-App 11-Language Voice Tour & Deterministic Slider Completion
- **Date:** 2026-12-13
- **Category:** User Flow / Accessibility / Privacy & Masking
- **Decision:** (1) Redesign `MainActivity` into a 3-tab Warm Ivory/Indigo/Teal shell (**Home**, **Activity**, **Settings**) fully localized across all 11 Indian languages, with a strictly in-memory `ActionLog` (max 30 sessions, zero disk writes, auto-cleared when `ShowhowService` stops) showing guided task titles, outcomes, and step trails; (2) add a 4-step in-app **Voice Tour** driven by `ShowhowService.speakNow()` (Sarvam Bulbul TTS + on-device fallback) that highlights cards inside `MainActivity` without triggering AccessibilityService self-events; and (3) capture non-PII `rangePercent` (`0..100`) on `SeekBar`/`Slider` nodes so `PlannerSource` auto-completes slider goals (Brightness, Volume, Text Size) deterministically with zero extra model calls.
- **Why:** Older users and their families need a calm post-onboarding home screen, a clear settings area, a reviewable session history without compromising zero-disk privacy, and spoken self-onboarding inside Showhow itself; meanwhile, Android `SeekBar` widgets do not navigate screens on drag, so tracking `rangePercent` prevents stuck highlight rings after the user adjusts a slider.
- **Jury Talking Point:** "Showhow even guides you through itself by voice in 11 Indian languages, keeps a live session Activity log strictly in RAM with zero disk persistence, and deterministically detects when you finish sliding a Brightness or Volume bar without wasting an extra AI call."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/MainActivity.kt`, `ActionLog.kt`, `ScreenSnapshot.kt`, `SnapshotCapture.kt`, `PlannerSource.kt`, `ShowhowService.kt`, `android/app/src/main/res/values*/strings.xml`.

## DEC-049 — Diagnostic Suggestion & Voice Consent Loop (`kind: "suggest"`)
- **Date:** 2026-12-13
- **Category:** User Flow / Architecture / Accessibility
- **Decision:** Extend `/v1/intent` (`intent.schema.json`, `intent.prompt.md`, `server/app/planner.py`) with `"kind": "suggest"` plus an optional localized `"reply"` field (backward-compatible with existing `flow`/`open_goal`/`refuse`/`unclear` contracts). When an elder describes a symptom without naming a fix (e.g., *"I'm not getting new messages on WhatsApp, kya karu?"*), the router briefly diagnoses the likely cause, proposes one safe concrete fix (`goal`), speaks the explanation + consent question (`reply`) in the user's language, and auto-rearms the mic in `ListenSheetActivity` alongside tappable **Yes, show me / No** buttons. Spoken or tapped consent (`VoiceCommands.classifyConsent`) starts `ShowhowService.startPlannerGoal(goal)` immediately with zero extra network round-trip.
- **Why:** Older users frequently describe *symptoms* ("WhatsApp isn't getting photos", "phone is full") rather than technical remedies ("open Manage storage"). Jumping straight into a destructive or unfamiliar flow without explaining *why* erodes trust; asking for consent first keeps Showhow calm, transparent, and human-in-the-loop without adding a new endpoint or multi-turn chat backend.
- **Jury Talking Point:** "When a grandmother says 'I'm not getting new messages on WhatsApp, what do I do?', Showhow reasons about the likely cause, explains in her language that storage may be full, asks permission to clear large files, and only begins step-by-step guidance once she says 'Yes'."
- **Implementation Anchor:** `planner/intent.schema.json`, `planner/intent.prompt.md`, `server/app/planner.py`, `android/app/src/main/java/app/showhow/IntentRouter.kt`, `VoiceCommands.kt`, `ListenSheetActivity.kt`.

## DEC-050 — Screen-Level Privacy Block on DigiLocker Document Viewer (`meta_data_zoom_layout` / `meta_toolbar`)
- **Date:** 2026-12-13
- **Category:** Privacy & Masking / Security
- **Decision:** Activate `AppLists.BLOCKED_SCREENS` for DigiLocker (`com.digilocker.android`) anchored on its verified document-viewer IDs (`com.digilocker.android:id/meta_data_zoom_layout` and `com.digilocker.android:id/meta_toolbar`, reason `digilocker_document`). Guidance works all the way through DigiLocker navigation and the Issued Documents list, then automatically blocks (`SanitizeResult.Blocked`), sends zero bytes to the server, pauses the live mic, and steps back the instant any Aadhaar/PAN/Driving Licence document opens.
- **Why:** Government identity documents contain unredacted personal details (name, DOB, address, QR code, ID numbers) that must never leave the device—even masked—while elders still need visual guidance navigating DigiLocker's menus up to the document.
- **Jury Talking Point:** "Showhow guides you right up to your Aadhaar card in DigiLocker, and the exact millisecond the document opens, our screen-level privacy gate kicks in—pausing the mic, hiding the overlay, and sending zero bytes off the phone."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/sanitizer/AppLists.kt` (`BLOCKED_SCREENS`).

## DEC-049 — WisprFlow-Style Auto-Listening Floating Voice Pill (`ListenSheetActivity`)
- **Date:** 2026-12-13
- **Category:** User Flow / Accessibility
- **Decision:** Replace the large modal listening sheet with a compact, WisprFlow-inspired dark-indigo/teal floating voice pill at the bottom of the screen that automatically begins recording on open (when `RECORD_AUDIO` is granted), renders a real-time 7-bar audio waveform driven by `Recorder.recordUtterance(onLevel)`, handles `stop`/`done`/`repeat` voice commands directly without network round-trips, auto-re-arms on unclear/silent utterances (up to 3× after TTS finishes), and tucks secondary controls (Type, *"Check this screen"*, Offline Guides) behind a single compact `⋯` toggle. Once intent is understood, it hands off smoothly to the non-touchable guide ring + Live Call Mode pill until the task completes or the user confirms by voice.
- **Why:** Older users should not have to tap twice (shortcut + mic button) or stare at a cluttered form covering the app they need help with. Making Showhow's own entry bar 1-tap auto-listening and visually minimal maximizes voice-first flow while keeping the underlying app visible.
- **Jury Talking Point:** "Summoning Showhow takes one tap or three volume presses—a minimal WisprFlow-style voice bar floats at the bottom, starts listening immediately with live waveform bars, and stays on the line hands-free until your task is done."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/ListenSheetActivity.kt`, `android/app/src/main/java/app/showhow/voice/Recorder.kt`.

## DEC-050 — In-APK Practice Payments Sandbox (`Abhyas Pay`) with Strict `PracticePayActivity` Self-Package Allowlist
- **Date:** 2026-12-13
- **Category:** Security / Accessibility / User Flow
- **Decision:** Embed a safe payment practice sandbox (`PracticePayActivity`, invented brand `"Abhyas Pay"`) inside `app.showhow` with plain Android Views, zero real accounts/money, and a pinned non-scrollable striped amber practice banner. Refine `DEC-013`'s blanket `app.showhow` event filter via `PracticeGuard` so `ShowhowService` processes events and snapshots from `app.showhow` **only** when `PracticePayActivity.isForeground == true` and the snapshot root is a verified `practice_*` layout, keeping `MainActivity`, `ListenSheetActivity`, `SetupActivity`, and `Overlay` ignored and keeping all real UPI/banking apps strictly blocked (`AppLists.BLOCKED_PACKAGES`).
- **Why:** Elders get stuck at payments—the exact task safe assistants refuse. Running the sandbox inside our own APK eliminates external install friction and lets `StepEngine` highlight real-world UPI UI complexity safely, while `PracticeGuard` preserves self-event loop protection everywhere else.
- **Jury Talking Point:** "Instead of hitting a dead-end refusal on UPI payments, Showhow opens a zero-stakes flight simulator inside the app—while keeping real Google Pay, PhonePe, and banking apps strictly blocked."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/practice/PracticePayActivity.kt`, `PracticeBridge.kt` (`PracticeGuard`), `ShowhowService.kt`, `AppLists.kt`.

## DEC-051 — Native English Practice UI + Localized Showhow Overlay & High-Contrast Palette
- **Date:** 2026-12-13
- **Category:** User Flow / Accessibility / Security
- **Decision:** Keep Practice Pay's internal UI in realistic English matching real Indian UPI layout density (7-screen flow: Home with search/actions/People/Bills/Manage, Contact Chat Thread, Amount, Bank Account Selector Confirm, Split UPI PIN, Success, Scam Collect Request) using Deep Slate (`#334155`) and Deep Plum (`#5B21B6`) buttons with crisp vector icons (zero emojis) while Showhow's overlay hints, voice guidance, practice banner, and Confidence Card speak in the user's chosen `AppLang` (`DEC-046`). Enforce a CI brand grep banning `"google pay"`, `"gpay"`, `"phonepe"`, `"paytm"`, `"bhim"`, and `"npci"` in `res/` and `practice/`.
- **Why:** Real Indian UPI apps default to English, so elders must learn to recognize `People`, `Pay`, `Choose account to pay with`, and `Decline` under Showhow's native-language guidance for genuine skill transfer. Avoiding Teal inside Practice Pay ensures `DEC-045`'s Teal (`#14B8A6`) ring pops with high contrast, and banning real brand names/logos ensures Practice Pay can never resemble a phishing clone.
- **Jury Talking Point:** "Practice Pay mirrors the real English layout density of Indian UPI apps—minus any cloned brand logos—while Showhow talks the elder through it in their own language, guaranteeing real-world skill transfer."
- **Implementation Anchor:** `android/app/src/main/res/layout/practice_screen_*.xml`, `.github/workflows/ci.yml` (brand grep).

## DEC-052 — Unified Live Call Voice & WisprFlow Pill for Practice (Zero Model Calls Mid-Lesson)
- **Date:** 2026-12-13
- **Category:** User Flow / Architecture / Privacy & Masking
- **Decision:** Reuse Showhow's WisprFlow auto-listening pill (`ListenSheetActivity`) for the `Refusal → Practice Offer` prompt and Live Call Mode (`CallMicLoop` with barge-in + AEC, `DEC-037`) with `ResilientStt` (`saaras:v4` → `OnDeviceStt`, `DEC-040`) and `SarvamBulbulSpeaker` → `AndroidTts` (`DEC-046`) throughout practice sessions, matching lesson commands (`repeat`, `slower` at `0.75x` rate + stronger ring pulse, `stop`, `restart`, contextual `yes`/`no`, scam-drill answers) 100% on-device in `VoiceCommands.classifyPractice` with zero LLM calls during lessons.
- **Why:** Older users need calm, natural pacing without a rigid 4-second cutoff timer, and unifying on Live Call Mode avoids competing `AudioRecord` loops and delivers instant, offline-capable voice control.
- **Jury Talking Point:** "During practice, Showhow stays on the line like a patient family member—you can interrupt anytime to say 'समझ नहीं आया' for a slower 0.75× explanation and a stronger highlight pulse, handled completely on-device."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/voice/VoiceCommands.kt`, `Speaker.kt`, `Overlay.kt`, `ListenSheetActivity.kt`, `ShowhowService.kt`.

## DEC-053 — Printed Practice PIN (`1234`), Custom Keypads (No `EditText`), and RAM-Only Digit Clearing
- **Date:** 2026-12-13
- **Category:** Security / Privacy & Masking
- **Decision:** Build all Practice Pay numeric keypads from plain `Button` views (never `EditText`), set `android:importantForAutofill="noExcludeDescendants"` on the root view, print the practice PIN `1234` directly on screen and speak it in the hint, hold entered digits solely in `PracticeKeypadBuffer` in RAM (zeroed in `onDestroy()` and never logged), and keep every payment tap manual with the user's own finger.
- **Why:** Elders must never be trained to type their real UPI PIN into a non-bank app, and avoiding `EditText` prevents soft keyboards, autofill managers, or clipboard history from capturing practice inputs.
- **Jury Talking Point:** "We print the fake PIN '1234' right on screen so nobody ever types their real UPI PIN, use custom buttons instead of text fields so autofill never triggers, and wipe digits from RAM on close."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/practice/PracticePayActivity.kt`, `PracticeBridge.kt` (`PracticeKeypadBuffer`).

## DEC-054 — Flexible Amount, Solo Confidence Run Graduation & Unspoiled Scam Drill
- **Date:** 2026-12-13
- **Category:** User Flow / Accessibility
- **Decision:** Allow any positive practice amount (`screen.stateEquals = "amount:nonzero"`) with a Read-Aloud verification prompt on Confirm; offer a **Solo Confidence Run** after guided completion (ring hidden, 6-second hesitation / wrong-tap voice safety net); and present the `practice-scam-collect` ₹500 prize trap **unspoiled** (no initial ring; if the user falls for the trap, show a shame-free `#C2410C` warning and *then* ring `Decline` so their finger builds muscle memory). Accept a spoken `Decline` as the sole voice-driven state change inside Practice Pay (safe because no money or PIN is involved and declining is the protective action).
- **Why:** Rigid ₹10-only scripts feel like Simon Says, spoiling the scam screen with a ring beforehand turns learning into a rubber stamp, and letting the elder complete a Solo Run proves genuine independence rather than dependency.
- **Jury Talking Point:** "Instead of spoiling the ₹500 scam test with a highlight ring up front, Showhow lets the user decide—and if they fall for it, a calm shield catches them and coaches their finger to tap Decline."
- **Implementation Anchor:** `flows/flow.schema.json`, `flows/practice-send-money.json`, `flows/practice-scam-collect.json`, `JsonFlowSource.kt`, `PracticePayActivity.kt`, `ShowhowService.kt`.

## DEC-055 — `refuse_secret` vs `refuse_payment_offer_practice` Split, Relation-Only Handoff & Lesson Buckets in `Prefs`
- **Date:** 2026-12-13
- **Category:** Privacy & Masking / Data Storage / Architecture
- **Decision:** Split `IntentRouter` refusals (and bump `intent.schema.json` to `contractVersion: 2`) into `refuse_secret` (hard stop for OTP/PIN/CVV/agentic requests) and `refuse_payment_offer_practice` (`do_now` vs `learn`), plus `WrongTapFormatter` which redacts third-party labels on non-practice apps. Extract only whitelisted family relation words (`भाई`, `बेटा`, etc., never names) for the 3-rule Confidence Card handoff, and persist only `{practice_send_state, practice_scam_state}` (`none` | `guided` | `unassisted`) in `Prefs.kt` (`DEC-044`) for spoken-only progress recall (no scores, badges, timestamps, or amounts).
- **Why:** Separating secret requests from payment tasks converts a dead-end refusal into safe teaching without diluting secret protection, while whitelisted relation words and 3-bucket state preserve strict PII minimization.
- **Jury Talking Point:** "When an elder says 'भाई को पैसे भेजने हैं', Showhow masks any numbers or names first, keeps only the safe relation word 'brother' for the final confidence handoff, and tracks progress strictly as 'guided' or 'unassisted' without storing a single rupee or name."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/IntentRouter.kt`, `PracticeCopy.kt` (`WrongTapFormatter`), `Prefs.kt`, `planner/intent.schema.json`, `server/app/planner.py`.

## DEC-056 — Remove Floating Top Live-Call Bar (`CallBarState`) to Unblock App Search Bars
- **Date:** 2026-12-13
- **Category:** Accessibility / User Flow
- **Decision:** Remove the top-of-screen touchable live-call control pill (`callBarView` / `CallBarState`) from `Overlay.kt` and `ShowhowService.kt`, returning `Overlay` strictly to a single full-screen non-touchable (`FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE`) `TYPE_ACCESSIBILITY_OVERLAY` window (consistent with `DEC-020`). Keep `CallMicLoop` Live Call Mode active during sessions so users can still say `"repeat"` or `"stop"` hands-free, or use `ListenSheetActivity`'s `⋯` drawer for **Say again** / **Stop**.
- **Why:** The floating pill at `Gravity.TOP` (`y = 36 dp`) occupied visual space and occluded top-of-screen search bars inside third-party apps (e.g., Settings, YouTube, Play Store, WhatsApp), making them hard to tap.
- **Jury Talking Point:** "Showhow keeps the top of every app 100% unobstructed—only our non-touchable highlight ring and hint card appear over the screen, while hands-free voice commands ('repeat', 'stop') stay live."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/Overlay.kt`, `android/app/src/main/java/app/showhow/ShowhowService.kt`.

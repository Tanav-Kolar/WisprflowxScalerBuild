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
- **Decision:** Draw any in-app overlays (future step highlights in Spec 02+) using `WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY` instead of requesting the `SYSTEM_ALERT_WINDOW` ("Draw over other apps") permission. *(Note: the floating help button itself was later moved to Android's native Accessibility button in DEC-011.)*
- **Why:** Older and first-time users already have to navigate Android's Accessibility settings (and Restricted Settings on Android 13+). Requiring a second special permission increases drop-off and expands the app's permission footprint unnecessarily.
- **Jury Talking Point:** "We avoid asking for the 'Draw over other apps' permission entirely by using `TYPE_ACCESSIBILITY_OVERLAY`, which cuts onboarding friction in half while staying within Android's accessibility security model."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/Bubble.kt` (`TYPE_ACCESSIBILITY_OVERLAY`), `.github/workflows/ci.yml` (blocks `SYSTEM_ALERT_WINDOW`).

## DEC-003 — Strict Data Minimization & No Cloud/ADB Backup
- **Date:** 2026-12-09
- **Category:** Privacy / Data Storage
- **Decision:** Set `android:allowBackup="false"` in the manifest, make zero network calls in the skeleton (enforced in CI), and persist **only** the floating bubble's side and Y-coordinate on disk. No screen content, user profile, or debug flags are stored on disk.
- **Why:** An accessibility app sees sensitive personal and financial screens. Minimizing stored state and disabling automatic backup ensures nothing sensitive can leak via ADB backup or Google Drive cloud backup.
- **Jury Talking Point:** "The only thing Showhow ever writes to disk is where you dragged the help button. Backups are disabled, and nothing about your screen is ever stored."
- **Implementation Anchor:** `android/app/src/main/AndroidManifest.xml` (`allowBackup="false"`), `android/app/src/main/java/app/showhow/Prefs.kt`, `.github/workflows/ci.yml` (blocks `INTERNET` for Spec 00).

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

## DEC-011 — Native Accessibility Button Only (Remove Custom Floating Bubble & Zero On-Device Storage)
- **Date:** 2026-12-09
- **Category:** Accessibility / User Flow / Data Storage
- **Decision:** Remove the custom 72dp yellow floating `Bubble` overlay (and `Prefs.kt`), keeping only two entry points: (1) Android's native Accessibility button/shortcut branded with our custom high-contrast yellow/black microphone adaptive icon (`@mipmap/ic_launcher`), and (2) Volume Down pressed 3× within 1.2s (non-consuming). Instruct users during setup to enable both `Use Showhow` and `Showhow shortcut` (and optionally set Android's Accessibility button size to Large).
- **Why:** Showing both a custom 72dp floating bubble and Android's native accessibility floating button creates visual clutter and confusion for older users. Relying on Android's native shortcut gives one unmistakable floating icon, eliminates ~190 lines of custom `WindowManager` overlay/drag/rotation code, avoids OEM overlay glitches, and removes the last `SharedPreferences` file so the app now stores **zero bytes** on disk. Tradeoff accepted: setup requires toggling both `Use Showhow` and `Showhow shortcut`, and Android controls the button's outer size (mitigated by filling the adaptive-icon safe zone and documenting Android's built-in "Large" button setting).
- **Jury Talking Point:** "Instead of cluttering an older user's screen with yet another floating widget, Showhow uses Android's own native Accessibility button with our custom high-contrast icon — zero duplicate buttons, zero overlay hacks, and literally zero bytes stored on disk."
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/ShowhowService.kt`, `android/app/src/main/res/drawable/ic_launcher_foreground.xml`, `ic_launcher_background.xml`, `android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`, `AndroidManifest.xml`, `MainActivity.kt`, `strings.xml`.

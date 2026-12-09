# Spec 00 — Repo skeleton and app shell

 It is the first of a series of specs; later specs add the sanitizer, step engine, planner, voice and evals on top of this skeleton. Build only what is described here.

## Goal

Create the open-source monorepo for Showhow, an Android app that helps older and first-time smartphone users in India use their own phone. When fully built, the user asks for help by voice and Showhow highlights what to tap in whatever app they are using. It never taps for them.

This skeleton delivers: a repo that builds from the command line, an installable Android app with an accessibility service, an always-available floating help button, a hardware-key shortcut, a placeholder listening sheet, a debug screen-tree dump, a minimal server and a minimal eval package, all with CI. **No speech recognition, no AI, no step guidance yet.**

## Fixed contract — be exact, do not substitute

### Repo layout
```
/android        Android app (Gradle project, Kotlin)
/server         Python FastAPI service (minimal)
/evals          Python package for the eval harness (minimal)
/planner        Shared planner prompt and schema (placeholders only)
/flows          Verified task flows (empty, README only)
/docs           Specs and architecture notes
README.md  LICENSE  .gitignore  .github/workflows/ci.yml
```
- License: Apache-2.0.
- `.gitignore` must exclude build output, local SDK paths (`local.properties`), keystores, `.env`, and `evals/fixtures/private/`.

### Android build
- Kotlin, Gradle Kotlin DSL, Gradle wrapper committed. Builds from a clean clone with only JDK 17 and the Android SDK installed: `cd android && ./gradlew assembleDebug`. Must not require Android Studio; it must also open cleanly in Android Studio.
- `minSdk 26`, `compileSdk` and `targetSdk` = latest stable.
- Application ID `app.showhow`, app label "Showhow". The product name may change: keep the name in one place (string resource + one Gradle value), no hardcoded "Showhow" elsewhere.
- UI framework for the app's own screens: Jetpack Compose. Windows drawn over other apps (the bubble and, later, highlights) are plain Android views, not Compose.
- No third-party dependencies beyond AndroidX, Compose and Kotlin standard libraries.

### Accessibility service
- One `AccessibilityService`, enabled by the user in system Accessibility settings.
- Config: window state and content change events, view-clicked events, retrieve window content, report view IDs, request the accessibility button, request key-event filtering.
- The service description string (shown in system settings) says in plain English: Showhow reads the screen only to point at what to tap; nothing is stored or sent. Keep it short; it will be translated later.
- All overlay windows use `TYPE_ACCESSIBILITY_OVERLAY`. Do **not** request `SYSTEM_ALERT_WINDOW`.

### Entry points (all open the same listening sheet)
1. **Floating bubble**, drawn by the service on the home screen and over every app while the service is on.
   - 72dp circle, high contrast, label "मदद". The label is a string resource.
   - Tap opens the sheet. Drag moves it; on release it snaps to the nearest left or right edge; position persists across restarts.
   - Long-press hides it and shows a short message explaining how to bring it back.
2. **Volume Down pressed 3 times within 1.2 seconds**, from any app, opens the sheet and re-shows the bubble if it was hidden. The key event is never consumed: volume must still change normally.
3. **System accessibility button / shortcut** (including "hold both volume keys"), when the user assigns it to Showhow, opens the sheet.

### Listening sheet (placeholder)
- An activity that opens as a translucent bottom sheet **over the current app**. Closing it returns the user to the app they were in, not to Showhow's main screen.
- Shows a large mic button, a status line, and the permanent line "Showhow सिर्फ़ रास्ता दिखाता है — दबाना आपको है" (Showhow only shows the way; you do the tapping).
- Requests microphone permission on first open. No speech recognition yet: tapping the mic shows "Coming soon".
- Tapping outside the sheet closes it.

### Main app screen
One Compose screen with:
- Service status (on or off) and a button that opens system Accessibility settings.
- A short note: on Android 13+, if the toggle is greyed out, go to App info → ⋮ → Allow restricted settings.
- A debug-only section (debug builds only): a switch for "Dump screen tree to logcat".

### Debug screen-tree dump
- Debug builds only, off by default, controlled by the switch above.
- On each window change, log the active window's tree to logcat under tag `SHOWHOW_TREE`: class, view ID, text, content description, clickable, password flag, visible-to-user, screen bounds, indented by depth.
- Never write tree content to disk. Never log anything in release builds.
- Log taps (view-clicked events) under `SHOWHOW_CLICK` with the same fields, debug only.

### Server
- `/server`: FastAPI app with `GET /health` → `{"status":"ok"}`. `Dockerfile` + `docker-compose.yml`. `docker compose up` works with no `.env`; include `.env.example` (empty or comments only).

### Evals
- `/evals`: a Python package with `pyproject.toml`, one trivial passing test, and a README stating the eval set will hold sanitized screen recordings and that `fixtures/private/` is never committed.

### Planner and flows
- `/planner/prompt.md` and `/planner/schema.json`: placeholder files with a header comment saying they are defined in a later spec.
- `/flows/README.md`: one paragraph saying verified flows land here in a later spec.

### CI
GitHub Actions on push and PR: build the debug APK, run `pytest` in `/evals`, and build the server image. All must pass.

### README
Opens with one paragraph on what Showhow is, then a quickstart: prerequisites (JDK 17, Android SDK, adb), build and install commands, how to enable the service, the restricted-settings note, and a short "what works so far" list. State plainly that guidance, voice and AI are not built yet.

## Boundaries — non-negotiable
- The app never taps, types, scrolls or submits on the user's behalf. Do not use `performAction` or gesture dispatch anywhere.
- No network calls from the Android app in this spec.
- Nothing about the user or the screen is stored, except the bubble position.

## Out of scope
Speech recognition, intent matching, highlights or step guidance, the sanitizer, any model or API key, onboarding beyond the main screen, release signing, Play Store packaging.

If something here is ambiguous, write `NEEDS CLARIFICATION:` in a comment and continue, rather than inventing scope.

## Verify before you finish
Run these and report actual output, not a summary:
1. From a clean clone: `./gradlew assembleDebug` succeeds; `./gradlew installDebug` installs on a connected phone.
2. `pytest` in `/evals` passes; `docker compose up` in `/server` serves `GET /health`.
3. List which items below you could not verify yourself (anything needing a physical phone), so the human can check them.

Manual checks on a real phone (the human will run these):
- [ ] Service can be enabled; main screen shows it as on
- [ ] Bubble appears on the home screen and stays over WhatsApp, YouTube and Settings
- [ ] Drag snaps to the edge; position survives closing the app and restarting the service
- [ ] Tap opens the sheet over the current app; closing returns to that app
- [ ] Long-press hides the bubble; Volume Down ×3 brings it back and opens the sheet; volume still changes
- [ ] Debug switch on → `adb logcat -s SHOWHOW_TREE` shows the tree when switching apps; switch off → nothing
- [ ] Release build (`assembleRelease`, unsigned is fine) logs nothing
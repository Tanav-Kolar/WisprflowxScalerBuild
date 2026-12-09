# Showhow

Showhow is an Android app that helps older and first-time smartphone users in India use their own phone. You ask for help by voice, and Showhow highlights what to tap in whatever app you are using. It never taps for you: it only shows the way, and the tapping is always yours.

**Status: offline guided steps (Spec 01).** Voice and AI are **not built yet**. Today the repo has the accessibility service, the native accessibility shortcut button with a custom high-contrast icon, a Volume Down ×3 shortcut, a listening sheet with bundled offline guided flows, a single non-touchable highlight overlay (pulsing ring + bilingual hint card), a stateless re-sync step engine, and a unit-tested on-device sanitizer (not yet connected to any network). Nothing is stored or sent anywhere, and the app makes no network calls.

## Quickstart (Android)

Prerequisites: JDK 17, the Android SDK (set `ANDROID_HOME`, or put `sdk.dir=/path/to/sdk` in `android/local.properties`), and `adb`. Android Studio is optional; the project also opens in it.

```bash
cd android
./gradlew assembleDebug      # build: app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug       # install on a connected phone (USB debugging on)
./gradlew testDebugUnitTest  # unit tests
```

### Turn it on

1. Open the app and tap **Open Accessibility settings**.
2. Find the app in the list, open it, and switch on both **Use Showhow** and **Showhow shortcut**. The main screen then shows "Service is on".
3. *(Optional)* In Android **Accessibility → Accessibility button**, set **Size** to **Large** and turn off **Fade when not in use** for maximum visibility.

**Android 13+:** if the toggle is greyed out, go to **App info → ⋮ → Allow restricted settings**, then try again.

### What works so far

- Accessibility service you can enable in system settings.
- System accessibility button / shortcut (using our custom high-contrast yellow/black mic icon, or "hold both volume keys") opens the listening sheet over any app.
- Volume Down pressed 3 times within 1.2 seconds opens the sheet; the volume still changes normally.
- A listening sheet over the current app: mic button ("Coming soon"), bundled guided-flow buttons under **"आप क्या करना चाहते हैं?"** (starting with **"अक्षर बड़े करें" / Make text bigger**), and the line "Showhow सिर्फ़ रास्ता दिखाता है — दबाना आपको है". Closing it returns you to the app you were in.
- Single non-touchable highlight overlay (`TYPE_ACCESSIBILITY_OVERLAY`): a full-screen pass-through pulsing yellow/black ring + bilingual hint card (with automatic goal completion and sheet-based Stop).
- Stateless re-sync step engine and first offline flow (`flows/settings-text-size.json`), validated against `flows/flow.schema.json`.
- On-device screen sanitizer (unit-tested, offline only — no network calls or `INTERNET` permission).
- Debug builds only: in-memory switches on the main screen to log the screen tree/taps (`SHOWHOW_TREE`, `SHOWHOW_CLICK`) and sanitized payloads (`SHOWHOW_SANITIZED`), plus engine decisions (`SHOWHOW_ENGINE`). All reset to off on restart; release builds log nothing.

Not built yet: speech recognition, spoken hints (TTS), intent matching from free text, tier-2 AI planner, any model or API key.

## Repo layout

| Folder | What it is |
|---|---|
| `android/` | Android app (Kotlin, Compose, Gradle Kotlin DSL) |
| `server/` | Minimal FastAPI service: `GET /health`. `docker compose up` in this folder works with no `.env`. |
| `evals/` | Python package for the eval harness (minimal). `pytest` runs its one test. |
| `planner/` | Planner prompt and schema (placeholders, defined in a later spec) |
| `flows/` | Verified task flows (`settings-text-size.json`) and Draft 2020-12 `flow.schema.json` |
| `docs/` | Specs and architecture notes |

The product name lives in one place: `appName` in `android/app/build.gradle.kts`.

## Principles

The app never taps, types, scrolls or submits for the user, and it stores nothing about the user or their screen on disk.

## License

Apache-2.0. See [LICENSE](LICENSE).

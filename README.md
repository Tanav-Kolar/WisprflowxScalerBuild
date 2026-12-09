# Showhow

Showhow is an Android app that helps older and first-time smartphone users in India use their own phone. You ask for help by voice, and Showhow highlights what to tap in whatever app you are using. It never taps for you: it only shows the way, and the tapping is always yours.

**Status: skeleton only.** Guidance, voice and AI are **not built yet**. Today the repo has the app shell: an accessibility service, a floating help button, and a placeholder listening sheet. Nothing is stored or sent anywhere, and the app makes no network calls.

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
2. Find the app in the list, open it, and switch it on. The main screen then shows "Service is on".

**Android 13+:** if the toggle is greyed out, go to **App info → ⋮ → Allow restricted settings**, then try again.

### What works so far

- Accessibility service you can enable in system settings.
- A floating "मदद" help button over the home screen and every app. Drag it and it snaps to the nearest edge; its position is remembered. Long-press hides it.
- Volume Down pressed 3 times within 1.2 seconds opens the sheet and brings the button back; the volume still changes normally. *(Logic is unit-tested; not yet confirmed on hardware.)*
- The system accessibility button / shortcut (including "hold both volume keys") opens the sheet when you assign it to the app.
- A placeholder listening sheet over the current app: mic button ("Coming soon"), status line, and the line "Showhow सिर्फ़ रास्ता दिखाता है — दबाना आपको है". Closing it returns you to the app you were in.
- Debug builds only: a switch on the main screen to log the screen tree and taps to logcat (`adb logcat -s SHOWHOW_TREE SHOWHOW_CLICK`). Off by default. Release builds log nothing.

Not built yet: speech recognition, intent matching, highlights and step guidance, the sanitizer, any model or API key.

## Repo layout

| Folder | What it is |
|---|---|
| `android/` | Android app (Kotlin, Compose, Gradle Kotlin DSL) |
| `server/` | Minimal FastAPI service: `GET /health`. `docker compose up` in this folder works with no `.env`. |
| `evals/` | Python package for the eval harness (minimal). `pytest` runs its one test. |
| `planner/` | Planner prompt and schema (placeholders, defined in a later spec) |
| `flows/` | Verified task flows (empty for now) |
| `docs/` | Specs and architecture notes |

The product name lives in one place: `appName` in `android/app/build.gradle.kts`.

## Principles

The app never taps, types, scrolls or submits for the user, and it stores nothing about the user or their screen except the help button's position.

## License

Apache-2.0. See [LICENSE](LICENSE).

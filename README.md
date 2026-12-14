> [!NOTE]
> **Archived Hackathon Repository:** This repository holds the original hackathon build of Showhow and is now archived. Active open-source development, releases, and issue tracking have moved to **[Tanav-Kolar/showhow](https://github.com/Tanav-Kolar/showhow)**.

# Showhow

Showhow is an Android app that helps older and first-time smartphone users in India use their own phone. You ask for help by voice, and Showhow highlights what to tap in whatever app you are using. It never taps for you: it only shows the way, and the tapping is always yours.

**Status: model layer + typed egress (Spec 03, Part A).** Voice (Spec 04) and the full eval harness (Spec 05) are **not built yet**. Today the repo has the accessibility service, the native accessibility shortcut button, a Volume Down ×3 shortcut, a listening sheet with a free-text input ("या यहाँ लिखिए / Or type here") and bundled offline guided flows, a single non-touchable highlight overlay, a stateless re-sync step engine, an on-device screen sanitizer + "What Showhow sends" transparency UI, an offline-first `IntentRouter` (mask → local refusal → local flow match → model), a `PlannerSource` step planner, a swappable backend + resilience chain, a compile-time typed `net/Egress.kt` choke point, and the `/server` FastAPI model switch. Nothing about the user or their screen is stored on disk.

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

### Server & Model Switching (Spec 03)

API keys live **only** on the server (never in the Android APK). The server starts cleanly with no keys (exposing key-free providers like `ollama`).

```bash
cd server
cp .env.example .env          # optional: add GEMINI_API_KEY, SARVAM_API_KEY, OPENROUTER_API_KEY
docker compose up --build     # binds to 127.0.0.1:8000, mounts ../planner read-only
```

To connect a USB-attached Android phone to your laptop's local server:

```bash
adb reverse tcp:8000 tcp:8000
```

- **Switch models:** In debug builds, open Showhow's main screen, scroll to **Debug**, set **Server URL** (default `http://127.0.0.1:8000`), tap **Refresh providers**, and pick **Auto (server default + fallback)**, any configured provider from `server/providers.toml`, or **On-device** (Part B).
- **Inspect every send:** Open **What Showhow sends** from the main screen or listening sheet to see every `SERVER` / `ON_DEVICE` payload, provider, latency, and outcome.

### What works so far

- Accessibility service you can enable in system settings.
- System accessibility button / shortcut (using our custom high-contrast yellow/black mic icon, or "hold both volume keys") opens the listening sheet over any app.
- Volume Down pressed 3 times within 1.2 seconds opens the sheet; the volume still changes normally.
- A listening sheet over the current app: mic button ("Coming soon"), bundled guided-flow buttons under **"आप क्या करना चाहते हैं?"** (starting with **"अक्षर बड़े करें" / Make text bigger**), and the line "Showhow सिर्फ़ रास्ता दिखाता है — दबाना आपको है". Closing it returns you to the app you were in.
- Single non-touchable highlight overlay (`TYPE_ACCESSIBILITY_OVERLAY`): a full-screen pass-through pulsing Teal/White/Slate ring + single-language hint card (with automatic goal completion and sheet-based Stop).
- Stateless re-sync step engine and offline flows (`flows/settings-text-size.json`, `flows/practice-send-money.json`, `flows/practice-scam-collect.json`), validated against `flows/flow.schema.json`.
- Practice Payments sandbox (`Abhyas Pay` inside the APK): turns payment refusals into a spoken practice offer (plus a 1-tap Home card), guides flexible-amount transfers + a Solo Confidence Run + an unspoiled ₹500 scam drill using Live Call Mode (`CallMicLoop` + WisprFlow pill), and closes with a 3-rule Confidence Card while keeping all real UPI/banking apps strictly blocked.
- On-device screen sanitizer (unit-tested, offline only — no network calls or `INTERNET` permission).
- Debug builds only: in-memory switches on the main screen to log the screen tree/taps (`SHOWHOW_TREE`, `SHOWHOW_CLICK`) and sanitized payloads (`SHOWHOW_SANITIZED`), plus engine decisions (`SHOWHOW_ENGINE`). All reset to off on restart; release builds log nothing.

Not built yet: speech recognition, spoken hints (TTS), intent matching from free text, tier-2 AI planner, any model or API key.

## Repo layout

| Folder | What it is |
|---|---|
| `android/` | Android app (Kotlin, Compose, Gradle Kotlin DSL) |
| `server/` | FastAPI model switch (`/v1/intent`, `/v1/step`, `/v1/providers`, `/health`) configured via `providers.toml`. `docker compose up` works with no `.env`. |
| `evals/` | Python package for the eval harness. `pytest` runs schema & sanitizer checks. |
| `planner/` | Single-source prompts & JSON schemas (`intent.*`, `step.*`, `contractVersion: 1`) shared by `/server`, Android assets, and `/evals`. |
| `flows/` | Verified task flows (`settings-text-size.json`) and Draft 2020-12 `flow.schema.json` |
| `docs/` | Specs and architecture notes |

The product name lives in one place: `appName` in `android/app/build.gradle.kts`.

## Principles

The app never taps, types, scrolls or submits for the user, and it stores nothing about the user or their screen on disk.

## License

Apache-2.0. See [LICENSE](LICENSE).

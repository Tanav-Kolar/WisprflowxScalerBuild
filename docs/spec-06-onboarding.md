# Spec 06 — Minimal onboarding: language, permissions, preferences & Sarvam multi-lingual

Seventh spec. Build it **after Spec 04**, so the permission list is final. It touches the main screen, a new setup activity, local preferences, the color palette (app + overlay), and multi-lingual hints & voice across all 11 Sarvam languages. Extend existing code; do not rewrite it. Build only what is described here.

## Goal

A first-time user, or the family member setting up the phone, goes from install to ready in **under 60 seconds and about 8 taps**:
1. Choose a language (any of the 11 Sarvam languages).
2. Approve permissions on one screen.
3. See "ready".

It must look calm, trustworthy, and effortless on camera: the finals demo films this flow for the judges.

## Fixed contract — be exact, do not substitute

### 1. Local Preferences & When Onboarding Shows
- **Persist non-sensitive app preferences on disk (`Prefs.kt` / `SharedPreferences`, `allowBackup="false"`):**
  - Store only non-sensitive app settings: `languageCode` (BCP-47, e.g. `hi-IN`, `en-IN`, `ta-IN`, etc.), `onboardingCompleted`, `speakHints`, `liveCallMode`.
  - **Zero user/screen/voice data on disk remains non-negotiable:** never persist screen snapshots, UI text, audio, transcripts, or PII.
- **Readiness & entry routing on app launch:**
  - **ready** = `ShowhowService.isConnected` (DEC-006) **and** microphone permission granted (`RECORD_AUDIO`).
  - If **not ready**:
    - If `onboardingCompleted` is false (or no language saved yet), open `SetupActivity` at **Screen 1 (Language)**.
    - If a language is already saved and only a permission is missing (e.g., an OEM battery manager killed the service later, or mic was revoked), open `SetupActivity` directly at **Screen 2 (Permissions)** with the missing item highlighted.
  - If **ready**, open `MainActivity` directly.
- `MainActivity` also has a **"Setup"** button (localized) to re-run onboarding or change language at any time.

### 2. Screen 1: Language (All 11 Sarvam Languages)
- Title: **"अपनी भाषा चुनिए / Choose your language"** (always shown in a clean dual header until a language is chosen).
- **2-column grid of large high-contrast tiles** (min height 64 dp, clear native script + small English subtitle for family helpers), covering all **11 Sarvam languages**:
  1. **English** (`en-IN`)
  2. **हिंदी** — Hindi (`hi-IN`)
  3. **தமிழ்** — Tamil (`ta-IN`)
  4. **తెలుగు** — Telugu (`te-IN`)
  5. **ಕನ್ನಡ** — Kannada (`kn-IN`)
  6. **മലയാളം** — Malayalam (`ml-IN`)
  7. **বাংলা** — Bengali (`bn-IN`)
  8. **मराठी** — Marathi (`mr-IN`)
  9. **ગુજરાતી** — Gujarati (`gu-IN`)
  10. **ਪੰਜਾਬੀ** — Punjabi (`pa-IN`)
  11. **ଓଡ଼ିଆ** — Odia (`od-IN`)
- One tap selects the language, persists `languageCode` in `Prefs` (and syncs `LocaleManager` on API 33+ for Android resource resolution), and moves directly to Screen 2. No separate confirm button.
- **What the language changes** (one `AppLang` enum/value, read from `Prefs` with device-locale fallback):
  - **Hint card (Spec 01 overlay):** shows **one large line** in the chosen language (no more dual-line clutter).
  - **AI Planner & Intent hints (`/v1/step`, `/v1/intent`):** pass `lang` (`en-IN`, `hi-IN`, `ta-IN`, etc.) to the server so `sarvam-105b-conversations` generates guidance directly in the user's chosen language.
  - **Spoken hints (TTS):** **Sarvam Bulbul TTS** via the server (`POST /v1/tts`) in the chosen language, with automatic fallback to **on-device Android TTS** (matching locale, or English if voice pack is absent) when offline or on error/timeout.
  - **Speech recognition (STT):** pass the chosen BCP-47 `langHint` to Sarvam `saaras:v4` (codemix still handles English + native mixing seamlessly).
  - **App screens (`SetupActivity`, `MainActivity`, `ListenSheetActivity`, `SendsActivity`):** localized `values-<lang>/strings.xml` resources for all 11 languages, splitting existing bilingual strings cleanly into per-locale files.
  - **Flow titles in the sheet:** displayed in the chosen language (with English fallback if a static JSON flow doesn't yet include that locale).

### 3. Screen 2: Permissions (one screen, live)
- Localized title: e.g. **"Two permissions, then you're ready"** (in the chosen language).
- **Two cards**, each with an icon, a one-line title, one plain line saying why, a status pill (`✓ On` in teal/emerald, or `Off` in muted slate/amber), and one large button:
  1. **Screen guidance.** Title: *"To point the way on screen"*. Why: *"Showhow only sees where to tap. It never taps for you."* (Product name from single source `app_name`.)
     - Button opens our service's Accessibility page directly where supported (`Settings.ACTION_ACCESSIBILITY_SETTINGS` with `:settings:fragment_args_key` for our component, safely falling back to `Settings.ACTION_ACCESSIBILITY_SETTINGS`).
     - Under the button, one line: *"Turn on both switches"* (service + shortcut, DEC-011).
  2. **Microphone.** Title: *"To hear what you say"*. Why: *"Only when you press the mic."*
     - Triggers the system permission dialog; if permanently denied, opens App settings instead (DEC-008).
- **Supersedes CHG-007's "ask on first mic tap".** Mic is requested here with clear context; ask-on-tap remains as a fallback if revoked later.
- **Live status:** both cards re-check in `onResume` and whenever `ShowhowService.isConnected` changes. When both are on, mark `onboardingCompleted = true` in `Prefs` and auto-advance to Screen 3 after **600 ms** (cancelled cleanly via `LaunchedEffect` if the user backs out).
- **Restricted-settings help shown only when needed:** if the user returns from Accessibility settings, the service is still off, and the device is on Android 13+, show one expandable card under Card 1: *"Is the switch greyed out?"* Expanding it shows 3 short numbered steps (App info → ⋮ → Allow restricted settings) + a button to open our App info page. Never show before that.
- Small text link at the bottom: *"What Showhow sends"* → `SendsActivity`.
- Back returns to Screen 1 (Language).

### 4. Screen 3: Ready
- A big Teal ✓ badge and localized **"Ready!"**
- Two ways to call Showhow, each with a clear icon/illustration:
  - *"Press volume-down three times"*
  - *"Or tap this button on screen"* (with the accessibility-button icon)
- **Live "try it":** while Screen 3 is visible, opening `ListenSheetActivity` via either shortcut shows a `✓ Well done!` toast (localized) and opens the sheet normally.
- One primary button: **"Start"** → `MainActivity`.
- If the phone is offline (or using Android TTS fallback) and the chosen language's on-device voice pack is missing, show a non-blocking one-line note with a button to system TTS settings.

### 5. Look and Feel — Warm Ivory + Deep Indigo + Teal Palette (App-Wide + Overlay)
Replaces the old yellow-and-black scheme across **all app screens AND the accessibility overlay**:
- **App surfaces:** Warm Ivory background (`#FAF9F6`), crisp white cards (`#FFFFFF`) with subtle slate border (`#E2E8F0`).
- **Typography & primary actions:** Deep Slate/Indigo text (`#0F172A` / `#1E293B`), Deep Indigo primary buttons (`#3730A3` with `#FFFFFF` text — WCAG AAA contrast ≥ 8.5:1).
- **Accents & live status:** Teal (`#0D9488` / `#14B8A6`) for active/granted pills, checkmarks, and highlights; muted warm slate (`#475569`) for secondary copy; soft coral/red (`#DC2626`) for errors/recording.
- **Accessibility Overlay (`Overlay.kt`):**
  - **Pulsing target ring:** vibrant Indigo/Teal (`#14B8A6` inner stroke + `#FFFFFF` halo + `#0F172A` outer outline) so it remains unmistakably visible over both light and dark third-party apps.
  - **Hint card:** Deep Slate/Indigo (`#F20F172A`) card with Teal border (`#14B8A6`) and large crisp white text (`#FFFFFF`, single line in the chosen language).
  - **Live-call pill:** Deep Slate/Indigo (`#F20F172A`) with Teal border (`#14B8A6`) and high-contrast action chips.
- **Readability & Accessibility:** Body text ≥ 20 sp on onboarding, buttons ≥ 64 dp tall, one primary action per screen. Every screen has TalkBack labels and live-region announcements for status changes.

### 6. Decision Log
Record new entries in `docs/decisions.md`:
- Local `SharedPreferences` for non-sensitive preferences while keeping zero user/screen/voice data persisted (supersedes zero-storage clause of DEC-011)
- Warm Ivory + Deep Indigo + Teal palette across app and overlay
- 11-language Sarvam multi-lingual stack (STT `saaras:v4` + LLM `sarvam-105b-conversations` + Bulbul TTS with Android TTS fallback; supersedes DEC-039's Android-only default)
- Mic requested during onboarding (supersedes CHG-007, fallback kept)
- One-language hint cards & conditional restricted-settings help

## Boundaries — non-negotiable
- Two content screens plus Ready. No account, no sign-in, no tutorials, no carousels, no name entry.
- **Zero user/screen/voice data written to disk.** Only non-sensitive app preferences (`languageCode`, `onboardingCompleted`, `speakHints`, `liveCallMode`) may live in `SharedPreferences` (`allowBackup="false"`).
- Onboarding never toggles a setting for the user. It only opens the right system page.

## Out of scope
Notification permission, battery-optimisation exemption prompts, a first-lesson walkthrough, family or helper accounts.

## Verify before you finish
1. Unit tests:
   - Readiness & initial-step routing logic (all combinations of service, mic, and saved language)
   - Language selection & hint line resolution across all 11 Sarvam languages (including fallback)
   - String key parity across `values/` and all `values-<lang>/` folders
   - Server `/v1/tts` (Sarvam Bulbul) proxy test: returns audio bytes, enforces input cap, logs zero hint text/audio
   - Server `/v1/step` & `/v1/intent` `lang` parameter forwarding test
2. Manual checks on the phone (demo rehearsal):
   - [ ] Fresh install → tap through and time it (target under 60 s and ~8 taps)
   - [ ] Test sideloaded APK (Files/browser) on Android 13+ to confirm restricted-settings help card appears after a failed attempt
   - [ ] Switch across multiple languages (e.g. English → Hindi → Tamil/Telugu): UI screens, hint card, Sarvam Bulbul spoken hints, and STT follow
   - [ ] Disable network / server: spoken hints fall back seamlessly to Android on-device TTS
   - [ ] Turn service off in Settings and reopen app: lands directly on Screen 2 (Permissions) with Screen guidance marked Off
   - [ ] Ready screen: Volume Down ×3 shows localized "Well done!" toast
   - [ ] TalkBack on: every control has a label

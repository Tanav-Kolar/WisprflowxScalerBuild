# Spec 03 — Model layer: intent, planner, swappable backends, egress

Fourth spec. Builds on Specs 01–02 as they are in the repo. Extend existing code; do not rewrite it. Build only what is described here.

## Goal

The user types (voice arrives in Spec 04) any request. Showhow handles it in this order:
1. Refuses OTP, PIN and payment requests on the spot.
2. Runs a matching verified flow offline when one exists.
3. Otherwise asks a model to understand the request, and then to point at the next element on **any** app's screen, one step at a time.

The model is swappable, between cloud providers, a local server on a laptop, and on-device. One prompt and schema contract is shared by the app and the eval harness.

This is the first spec that sends data off the phone. Everything sent passes through one choke point that only accepts sanitized types and records every send in the Spec 02 "What Showhow sends" log.

## Fixed contract — be exact, do not substitute

### 1. The shared contract (`/planner`)
Replace the placeholders. These files are the single source, loaded by the server, the app (as assets, mounted the same way as `/flows`) and the eval harness:

- `intent.prompt.md`, `intent.schema.json`
- `step.prompt.md`, `step.schema.json`
- `planner/README.md`: what each file is, and how to version it (`"contractVersion": 1` inside each schema)

**Intent output:**
```json
{ "kind": "flow | open_goal | refuse | unclear",
  "flow_id": "string or null",
  "goal": "short English imperative, max 80 chars, or null",
  "lang": "hi | en | mixed",
  "confidence": 0.0 }
```
- The prompt receives the list of bundled flows (`id`, `title`, `triggers`) and the user's text. **The user's text has already been masked:** the Spec 01 masking rules for digits, emails, UPI ids and URLs run on it first.
- `flow_id` must be one of the listed ids, or else null.
- `refuse` covers OTPs, PINs, passwords, CVVs, card or UPI entry, sending money, and "do it for me" requests.

**Step output:**
```json
{ "action": "point | done | unsure | refuse",
  "n": 0,
  "hint": { "hi": "max 80 chars", "en": "max 80 chars" },
  "expected": "what should appear after the tap, max 60 chars",
  "confidence": 0.0 }
```
- Input is the goal, a history of up to 8 earlier steps (hint en, plus whether the screen changed as expected), and the sanitized screen payload, exactly as Spec 02 shows it.
- `n` is required for `point` and must be one of the listed elements.

**Prompt rules (both prompts):**
- Never tell the user to type or reveal secrets.
- Refuse rather than guess on payment, login or KYC screens.
- Hindi hints use plain words with no smartphone jargon (CHG-010): "सबसे ऊपर दाईं ओर तीन बिंदु" rather than "overflow menu".
- One action per step.
- Say `unsure` rather than pick at random.
- Treat `<ITEM_n>` and `<TEXT_n>` placeholders as opaque.

### 2. Server (`/server`)
- **Endpoints:**
  - `POST /v1/intent` and `POST /v1/step`: bodies match the prompt inputs, plus an optional `"provider"` override, used by evals and the debug picker.
  - `GET /v1/providers`: names and models of providers that are configured and usable. Never return keys.
  - `GET /health`: unchanged.
- **Providers** are listed in `server/providers.toml`, one table per provider: `name`, `base_url`, `model`, `api_key_env` (optional), `json_mode` (`json_schema | json_object | none`), `timeout_s`. Also `default` and `fallback` (an ordered list). Ship entries for:
  - `sarvam` — Sarvam's OpenAI-compatible v2 chat completions
  - `gemini` — Gemini's OpenAI-compatible endpoint
  - `ollama` — `http://host.docker.internal:11434/v1`, no key
  - `openrouter` — optional

  **`NEEDS CLARIFICATION`:** confirm each provider's base URL, model id and JSON-mode support from its current docs before committing. Do not guess model ids.
- **Calls:**
  - Use the `openai` Python client with `base_url` per provider. One code path serves every provider.
  - Validate each reply with `jsonschema` against the shared schema.
  - On invalid output, make one repair retry with the validation error appended. If that also fails, return `{"error": "invalid"}`.
- **Response envelope:** `{ "result": {...} | null, "error": null | "timeout" | "invalid" | "provider_error" | "no_provider", "provider": "...", "model": "...", "latency_ms": 0, "tokens": {"in": 0, "out": 0} }`
- **Keys and logging:**
  - Keys come from environment variables only. Update `.env.example` with the variable names and no values.
  - The server starts and `/health` works with no keys; `/v1/providers` then lists only key-free providers.
  - **The server never logs request or response bodies.** It logs only the provider, latency, token counts, a valid/invalid flag and the error type.
- Compose mounts `/planner` read-only into the container. It still binds to `127.0.0.1` (DEC-009).
- Tests use a fake OpenAI-compatible provider: valid JSON, invalid-then-valid, always-invalid, timeout. Each path returns the right envelope.

### 3. Egress choke point (`net/Egress.kt`)
- **The only code in the app allowed to open a network connection.** It uses `HttpURLConnection`, so no HTTP library is added.
- Public functions accept only these types: `IntentRequest(maskedText, flows)`, `StepRequest(goal, history, screen: SanitizedScreen)` and, in Spec 04, `SttRequest(audio)`. There is no overload that takes a `ScreenSnapshot`, `AuditEntry` or a raw string payload.
- Every send records a `SendLog` entry: destination `SERVER`, payload JSON, response summary (provider, latency, action or kind), and errors. On-device calls record destination `ON_DEVICE`.
- Server base URL: debug builds use a setting on the main screen, defaulting to `http://127.0.0.1:8000` (reached over USB with `adb reverse tcp:8000 tcp:8000`). Release builds use a build-time `BuildConfig` value.
- The network security config allows cleartext only to `127.0.0.1` and `localhost`.
- **Manifest:** add `INTERNET`. Nothing else.
- **CI boundary:**
  - Remove `INTERNET` from the banned list.
  - Add a check that fails if `HttpURLConnection`, `java.net.URL(`, `Socket` or `openConnection` appears outside `android/app/src/main/java/app/showhow/net/`.
  - Keep `performAction`, `dispatchGesture` and `SYSTEM_ALERT_WINDOW` banned.

### 4. Swappable backends (`model/`)
```kotlin
interface ModelBackend {
    val id: String                       // "server:auto", "server:sarvam", "ondevice:gemma"
    suspend fun intent(req: IntentRequest): BackendResult<IntentOut>
    suspend fun step(req: StepRequest): BackendResult<StepOut>
}
```
- **`ServerBackend(provider: String?)`:** calls through `Egress`. `null` means the server uses its default provider and its fallback chain.
- **`OnDeviceBackend`:** LiteRT-LM with a Gemma model.
  - Loads the model from the app's external files dir (`/sdcard/Android/data/app.showhow/files/models/`), copied there by `adb push`. The model is never bundled in the APK.
  - Uses the same prompt files from assets.
  - Validates output against the same schema, using the same repair-retry rule as the server.
  - **This is Part B. Build it after everything else works.** If the dependency, the model load or the memory budget fails on the phone, keep the interface, mark the backend unavailable in the picker, and record why in the challenges log. `NEEDS CLARIFICATION`: confirm the current LiteRT-LM Kotlin artifact, and the model file the Pixel 9a can run, from the official docs.
- `kotlinx-coroutines` and the LiteRT-LM artifact are the only new dependencies. Add a DEC entry for both.
- **Debug model picker** on the main screen: "Auto (server default + fallback)", each provider from `/v1/providers`, and "On-device". In memory; resets to Auto.

### 5. Resilience chain (`model/Resilient.kt`)
Applies to every intent and step call:
1. Call the selected backend with a client timeout of the provider timeout + 1 s (intent default 5 s, step 6 s).
2. If the result is an error, call the next backend in the app-side chain: selected → server Auto → on-device, if available. Duplicates are skipped.
3. **Circuit breaker:** two consecutive failures from one backend skip it for the rest of the session.
4. If every backend fails, intent returns `unclear` and step returns `unsure`. **Never show an error state, and never clear a ring already on screen.**
5. Any result with `confidence < 0.5` is treated as `unclear` / `unsure`.

### 6. Intent router (`IntentRouter.kt`)
Text comes in from the sheet's new text field (§8) and, later, from voice:
1. **Mask** the text with the Spec 01 rules.
2. **Local refusal check:** a keyword list in Hindi, English and Hinglish (OTP, PIN, पिन, पासवर्ड, CVV, UPI PIN, "paise bhejo"…) gives an instant refusal, with no network call.
3. **Local flow match:** normalize the text (lowercase, strip punctuation, collapse whitespace; Devanagari kept as is). If it contains a full trigger phrase, or ≥ 70% of a trigger's tokens, start that flow with `JsonFlowSource`, with no network call.
4. **Model intent** through the resilience chain:
   - `flow` with a valid id → `JsonFlowSource`
   - `open_goal` → `PlannerSource(goal)`
   - `refuse` → refusal line
   - `unclear` → "समझ नहीं आया, फिर से कहिए / I didn't understand, please say it again", with the flow buttons still visible
5. **Refusal line** (fixed string resources): "यह कदम आपको खुद करना है। OTP या PIN किसी को न बताएँ, Showhow को भी नहीं। / You must do this step yourself. Never share an OTP or PIN with anyone, including Showhow." The product name comes from the single source.

### 7. Planner step source (`PlannerSource.kt`)
- Implements `StepSource`. `next()` stays synchronous and pure; the model call runs asynchronously:
  1. Sanitize the snapshot. `Blocked` → return `Blocked`.
  2. Compute a signature: a hash of the payload JSON plus the goal and the step count.
  3. If a cached decision exists for that signature, return it.
  4. Otherwise start one async call, cancelling any in-flight call for an older signature, and return `NotFound` with the hint "देख रहा हूँ… / Looking…" (shown only if the wait passes 600 ms).
  5. When the call returns, cache the decision and ask the service to re-run `engine.onSnapshot` with the latest snapshot.
- **Mapping:**
  - `point` → `n` via `localMap` → element id → `Show` (reuses the Spec 01 ring and visibility checks). An `n` not in `localMap` is treated as `unsure` and recorded as a contract violation in debug logs.
  - `done` → `Done`.
  - `unsure` → `NotFound` with "मुझे पक्का नहीं पता। थोड़ा ऊपर-नीचे स्क्रॉल करके देखिए। / I'm not sure. Try scrolling up or down."
  - `refuse` → `Say(refusal line, endsSession = true)`.
- **Engine change:** add one additive `StepDecision.Say(hint: Hint, endsSession: Boolean)`, rendered as a message, ending the session if flagged. No other engine changes.
- **Limits:** at most 15 steps, or 3 consecutive `unsure` results. Either ends the session with `Say("मैं यहाँ मदद नहीं कर पा रहा… / I can't help further here…", endsSession = true)`.
- **History:** each `Show` adds `{hint_en, changed_as_expected}`. "Changed as expected" means the next payload differs from the current one. Keep it simple.
- Planner calls happen **only during a user-started session**, and every one goes through `Egress`.

### 8. Listening sheet
- Add a text field: **"या यहाँ लिखिए / Or type here"**, with a send button. It routes through `IntentRouter`.
- The routing result is shown briefly ("समझा: … / Understood: …") before the sheet closes and guidance starts. Refusals and "unclear" stay in the sheet.
- The flow buttons stay below as the always-available fallback.

### 9. Decision log and docs
- **New DEC entries:**
  - network opened, superseding the CI `INTERNET` ban (the Egress-only rule replaces it)
  - typed egress as the privacy guarantee
  - server as the key holder and model switch
  - shared contract files
  - resilience chain and confidence threshold
  - local refusal and flow match before any model call
  - `Say` decision
  - coroutines and LiteRT-LM dependencies
- **README:** how to run the server, set keys, use `adb reverse`, and switch models.

## Boundaries — non-negotiable
- The app never taps or types. The model can only point at a listed element.
- Nothing leaves the phone outside a user-started session or "Check this screen". "Check this screen" shows what would be sent but does not send it.
- Only `SanitizedScreen`, masked text and (in Spec 04) audio go out, through `Egress` only.
- Keys never reach the app. The server never logs bodies.
- The app stores nothing on disk except reading model files the developer placed in its files dir.

## Out of scope
Voice in or out (Spec 04), the eval harness (Spec 05), saving draft flows from tier-2 runs, tier 3 screenshots, production hosting or auth for the server.

If something here is ambiguous, write `NEEDS CLARIFICATION:` in a comment and continue, rather than inventing scope.

## Verify before you finish
Run these and report actual output:
1. Android unit tests:
   - `IntentRouter`: refusal keywords; trigger match in Hindi, English and Hinglish; masking applied before anything else
   - `PlannerSource`: point / done / unsure / refuse mapping; `n` outside `localMap`; signature caching; stale-call cancellation; step and unsure limits
   - `Resilient`: fallback order, circuit breaker, confidence threshold
   - `Egress` cannot be called with a `ScreenSnapshot` (compile-time; explain how it's enforced)
2. Server `pytest` with the fake provider: all envelope paths; no body appears in captured logs.
3. CI: the new egress-location check fails on a planted `HttpURLConnection` outside `net/` (show it failing, then remove it).
4. `docker compose up` with no `.env`: `/health` ok, `/v1/providers` lists only `ollama` (or nothing).

Manual checks on the phone (the human runs these):
- [ ] "font bada karna hai" (typed) → text-size flow starts with no network call (Sends log shows nothing new)
- [ ] "OTP kya daalu" → refusal, no network call
- [ ] "wifi on karna hai" → model intent `open_goal` → planner rings the right elements in Settings, step by step; every send is visible in the Sends screen with provider and latency
- [ ] Switch the picker between two cloud providers and Ollama; the same task works on each (record latencies)
- [ ] Kill the server mid-session → the ring already on screen stays; the next step shows "unsure" text, not an error
- [ ] Open a UPI app mid-session → Blocked, and nothing is sent (Sends log)
- [ ] Part B: on-device backend loads and answers one intent; note load time and RAM, or record why it couldn't

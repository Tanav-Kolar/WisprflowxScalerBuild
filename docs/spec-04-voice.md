# Spec 04 — Voice in and out

Fifth spec. Builds on Specs 01–03. Extend existing code; do not rewrite it. Build only what is described here.

## Goal

The user taps the mic and speaks in Hindi, English or a mix of the two. Showhow shows what it heard, routes it through the Spec 03 intent router, and **speaks** each hint aloud as guidance runs. Speech recognition and speech output are both swappable: a cloud backend through the server, and an on-device backend.

## Fixed contract — be exact, do not substitute

### 1. Speech-to-text (`voice/SpeechToText.kt`)
```kotlin
interface SpeechToText {
    val id: String                      // "server:sarvam", "ondevice:android"
    suspend fun transcribe(audio: PcmAudio, langHint: String?): SttResult  // text + detected lang, or error
}
```
- **`ServerStt`:** sends a WAV (16 kHz, mono, 16-bit) through `Egress.stt(SttRequest)` to `POST /v1/stt` on the server. The server calls Sarvam speech-to-text with the key from the environment and returns `{text, lang, provider, latency_ms}` or a typed error.
  - Use a mode that handles mixed Hindi and English speech.
  - **`NEEDS CLARIFICATION`:** confirm the current Sarvam STT model id, request format and language parameter from Sarvam's docs before committing.
  - The server never logs or stores audio or transcripts.
- **`OnDeviceStt`:** Android `SpeechRecognizer`, using the on-device recognizer where the API and installed language packs allow it. It must not silently fall back to a cloud recognizer; if on-device isn't available, the backend reports itself unavailable.
  - **`NEEDS CLARIFICATION`:** record in the challenges log how well it handles mixed Hindi-English speech on the Pixel 9a.
- The debug picker gets an STT row: Server (Sarvam) / On-device. Default: Server, falling back to on-device on error or timeout (8 s).

### 2. Recording (`voice/Recorder.kt`)
- Request `RECORD_AUDIO` the first time the mic is tapped (CHG-007). Keep the Spec 00 recovery path for permanent denial.
- **Tap the mic:**
  - The button pulses and the sheet shows "बोलिए… / Speak…".
  - Record with `AudioRecord` into memory.
  - Recording stops after 1.2 s of silence following speech (simple energy threshold), after 10 s, or on a second tap.
- **Audio storage:** audio is held in memory only, never written to disk, and dropped as soon as the transcript returns or fails.
- **After the transcript:**
  - Show "आपने कहा: … / You said: …" in large text.
  - Send the transcript to `IntentRouter.route(text)`.
  - If the router answers `unclear`, re-arm the mic once automatically and show the "say it again" line.
- **Logging:** each STT send is recorded in the Sends log as destination `SERVER` with the payload summary "audio, N.N s" — **never the audio itself** — plus the provider, latency and the transcript length (not the transcript).

### 3. Spoken guidance (`voice/Speaker.kt`)
```kotlin
interface Speaker { val id: String; fun speak(hint: Hint); fun stop() }
```
- **`AndroidTts` (default):** on-device `TextToSpeech`.
  - Speaks the Hindi line at speech rate 0.85.
  - If no Hindi voice is installed, it speaks the English line, and the main screen shows a one-line note on how to install Hindi voice data.
- **`ServerTts` (optional, Part B):** `POST /v1/tts` → Sarvam text-to-speech → audio played in memory. **`NEEDS CLARIFICATION`:** confirm the current model and voice ids before committing.
- **When it speaks:**
  - on every new `Show` step
  - on every `NotFound`, `OffPath`, `Blocked` and `Say` message, and on completion
  - **not** when the ring merely repositions on scroll; it re-speaks only if the step id or the message changes
- Speech uses the accessibility audio stream, so it is heard over the app underneath. It stops when the session stops.
- A main-screen toggle "आवाज़ में बताएँ / Speak hints" defaults to on. It is held in memory, so it resets each time the app starts, the same as every other setting (nothing is stored).

### 4. During a session
- Opening the sheet while a session runs shows three large buttons:
  - **"दोबारा सुनाइए / Say it again"** re-speaks the current hint
  - **"रोकें / Stop"** ends the session (already present)
  - **the mic,** for a new request, which replaces the session
- There is no always-listening microphone. The mic is only on while the sheet shows "Speak…".

### 5. Server
- `POST /v1/stt` (multipart WAV, at most 1 MB) and `POST /v1/tts` (Part B). Both use the same envelope and logging rules as Spec 03, with no bodies, audio or text in logs.
- Add the providers to `providers.toml` under an `[stt]` and a `[tts]` section.
- Fake-provider tests for both.

### 6. Decision log
New entries:
- push-to-talk only, with no always-on mic
- audio kept in memory and never logged
- on-device TTS as the default
- STT fallback order
- what the Sends log records for audio

## Boundaries — non-negotiable
- The mic is only on after a user tap and while the sheet is open.
- Audio never touches the disk, and the server never stores it.
- Voice does not change what the model can do: it only produces text for the Spec 03 router.

## Out of scope
Wake words, continuous listening, voice commands without opening the sheet, Teach-mode narration, voice cloning.

If something here is ambiguous, write `NEEDS CLARIFICATION:` in a comment and continue, rather than inventing scope.

## Verify before you finish
1. Unit tests:
   - silence detection on synthetic PCM (speech then silence, all silence, a 10 s cap)
   - WAV header correctness
   - the speak-only-on-change rule
   - the STT fallback order
2. Server `pytest` for `/v1/stt` and `/v1/tts` with fake providers. Logs contain no transcript or audio bytes.

Manual checks on the phone (the human runs these):
- [ ] "font bada karna hai" spoken with a TV on in the background → transcript shown → text-size flow starts and each hint is spoken
- [ ] "Settings mein wifi kaise chalu karte hain" → planner guidance, spoken
- [ ] "OTP batao" → spoken refusal
- [ ] Mid-session "Say it again" works; Stop silences speech immediately
- [ ] Switch STT to on-device; note accuracy on 5 mixed-language phrases versus Sarvam (for the eval notes)
- [ ] Airplane mode: on-device STT plus a tier-1 flow still works end to end, or the limitation is recorded

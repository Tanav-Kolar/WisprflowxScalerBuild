# Spec 02 — Sanitizer proof: audit trail, "What Showhow sends", capture tool, leak report

Third spec in the series. It builds on Spec 01 as it is in the repo. Extend existing code; do not rewrite it. Build only what is described here.

**Why this comes before the AI layer:** Spec 03 is the first spec that sends anything off the phone. Before that happens, three things must be possible:
- the user can see what would be sent, on the phone
- the developer can see what was redacted, rule by rule, on real recorded screens
- a leak check against the developer's own real secrets passes, or fails visibly

## Goal

1. **Audit trail:** for every element on a screen, the sanitizer records what happened to it and which rule did it.
2. **Screen-level blocks:** a package can be blocked on one screen only, not just as a whole app (needed for DigiLocker).
3. **"What Showhow sends" screen:** an on-phone, in-memory view of the exact payload for recent screens, with a raw-versus-sent comparison. It ships in release builds.
4. **"Check this screen" button:** one tap from the listening sheet shows what Showhow would send for the app underneath.
5. **Capture tool (debug only):** records raw screens and whole-task trajectories off the phone, without writing anything to disk on the phone.
6. **Sanitizer report:** runs the *real Kotlin sanitizer* over the recorded screens and produces an HTML report plus a canary leak scan.

**Still no network.** `INTERNET` stays blocked by CI.

## Fixed contract — be exact, do not substitute

### 1. Audit trail (`sanitizer/Audit.kt`)
- Add `fun sanitizeWithAudit(screen: ScreenSnapshot): AuditedResult`, where `AuditedResult(result: SanitizeResult, audit: List<AuditEntry>)`.
- `AuditEntry(elementId: Int, rawText: String?, rawDesc: String?, role: String, outcome: Outcome, rules: List<Rule>, sentLabel: String?, n: Int?)`
  - `Outcome` is `KEPT`, `MASKED` (kept, label changed) or `DROPPED`.
  - `Rule` is an enum with stable string ids: `BLOCKED_APP`, `BLOCKED_SCREEN`, `NOT_ACTIONABLE`, `INVISIBLE`, `PASSWORD`, `PASSWORD_WRAPPER`, `EMAIL_OR_UPI`, `URL`, `PHONE`, `DIGITS`, `PERSONAL_ITEM`, `LONG_TEXT`, `CAP_TRUNCATED`.
- The existing `sanitize()` keeps its exact signature and output and is implemented on top of `sanitizeWithAudit`. All Spec 01 tests must pass unchanged.
- **`AuditEntry` holds raw screen text.** It must never be `@Serializable` and must never be passed to any type the network layer (Spec 03) accepts. Put a comment on the class saying so.
- The audit covers every element in the snapshot, including dropped ones, so the counts add up: seen = kept + masked + dropped.

### 2. Screen-level blocks (`sanitizer/AppLists.kt`)
- Add `BLOCKED_SCREENS: List<ScreenBlock>`, where `ScreenBlock(packageName: String, anchor: FlowMatcher, reason: String)` reuses the Spec 01 matcher.
- If the package matches and the anchor is present, the sanitizer returns `Blocked("blocked_screen:<reason>")` and the engine returns `Blocked`, exactly like a blocked app.
- First entry: DigiLocker's document viewer, so guidance and sending work up to the document list but stop at the document itself. **`NEEDS CLARIFICATION`:**
  - the human confirms this privacy rule
  - the human confirms DigiLocker's package id
  - the human fills in the anchor from `SHOWHOW_TREE` dumps
  - leave the entry commented out until then

### 3. In-memory sanitize log (`sanitizer/SendLog.kt`)
- A ring buffer of the last 20 `LogEntry(atMs, packageName, blocked: Boolean, reason: String?, payloadJson: String?, audit: List<AuditEntry>, destination: Destination)`.
  - `Destination` is `NONE` in this spec. Spec 03 adds `ON_DEVICE` and `SERVER`.
- An entry is added when:
  - the payload changes during an active guided session (consecutive identical payloads are skipped)
  - "Check this screen" is used
  - the debug "Log sanitized payload" switch is on
- Memory only. It is cleared when the service stops, and nothing is written to disk.

### 4. "What Showhow sends" screen (`SendsActivity.kt`, Compose, all builds)
- Reachable from the main screen ("Showhow क्या भेजता है / What Showhow sends") and from the listening sheet. Use string resources; the product name comes from the single source, never hardcoded.
- Banner while `Destination` is `NONE`: **"अभी कुछ भी फ़ोन से बाहर नहीं जाता। नीचे वही है जो भेजा *जाता*। / Nothing leaves the phone yet. Below is what *would* be sent."**
- List of log entries, newest first. Each shows the app name (from the package manager, falling back to the package id), the time, and either "Blocked" with its reason or the counts (seen / sent / masked / dropped).
- Tapping an entry opens two tabs:
  - **"भेजा गया / Sent":** the exact payload JSON, pretty-printed in monospace, with a copy button. This is byte-for-byte what Spec 03 will send.
  - **"स्क्रीन बनाम भेजा / Screen vs sent":** one row per audit entry: raw label → sent label (or "dropped"), plus a chip per rule id. Masked parts of the raw label are highlighted. Rows can be filtered by outcome.
- A "Clear" button empties the buffer.
- Raw text is shown only on the user's own phone, from memory. It is never copied by the copy button, because the copy button copies the payload only.

### 5. "Check this screen" (listening sheet)
- Add a secondary button to the sheet: **"यह स्क्रीन जाँचें / Check this screen"**.
- When tapped:
  1. The sheet closes.
  2. After 300 ms the service snapshots the app underneath.
  3. It runs `sanitizeWithAudit` and logs the entry.
  4. It opens `SendsActivity` on that entry.
- This works with no active session, and is how the user (and the judges) see redaction on WhatsApp, Settings or any app.

### 6. Capture tool (debug builds only)
Purpose: get raw screens and full-task trajectories off the phone, for the report and for evals, **without the app writing files**.

- **Debug section on the main screen:**
  - **"Record task" switch** (in memory, off on restart). While on, every settled snapshot of a non-Showhow app and every view-clicked event becomes part of one trajectory with a new id. Turning it off ends the trajectory.
  - A **"Goal for this recording"** text field, sent as trajectory metadata.
- **Output to logcat** under tag `SHOWHOW_CAPTURE`:
  - Each record is JSON → gzip → base64, split into chunks of at most 3,000 characters.
  - Each chunk line is `CAP <trajectoryId> <recordSeq> <chunkIdx>/<chunkTotal> <data>`.
  - Record types: `meta` (goal, device model, Android version, app version), `screen` (full `ScreenSnapshot`, password text already null), `click` (the same fields `UiInteraction` has).
- **Release builds:** the capture code is removed, using the same `BuildConfig.DEBUG` gate plus the R8 log stripping already in place.
- **`evals/tools/pull_captures.py`:**
  - Reads `adb logcat -d -s SHOWHOW_CAPTURE` and reassembles the chunks.
  - Verifies chunk counts and fails loudly on a gap.
  - Writes `evals/fixtures/private/<package>/<trajectoryId>/{meta.json, 0001.screen.json, 0002.click.json, …}`.
  - `--clear` runs `adb logcat -c` afterwards.
- Everything pulled lands in `fixtures/private/`, which is already gitignored. Moving a file to `fixtures/public/` is a manual, reviewed step (see §8).

### 7. Sanitizer report (JVM, one source of truth)
The report must run the **real Kotlin sanitizer**. Do not port it to Python.

- **Gradle task** `./gradlew :app:sanitizerReport -PfixturesDir=../../evals/fixtures`. Implement it as a JVM unit-test class excluded from the normal `testDebugUnitTest` run and enabled only through this task.
  - It reads every `*.screen.json` under `private/` and `public/`.
  - For each, it writes `*.sanitized.json` (the payload) and `*.audit.json` (the audit) next to it.
- **HTML report:** `evals/reports/sanitizer-report.private.html`, gitignored, because it contains raw text. One self-contained file:
  - **Summary at the top:** screens processed, blocked screens, elements seen / sent / masked / dropped, counts per rule, and canary results.
  - **Then one section per screen:** on the left, the raw elements with masked spans highlighted and dropped rows struck through, each with rule chips; on the right, the exact payload JSON.
- **Canary leak scan:**
  - The human writes `evals/fixtures/private/canaries.txt`, one secret per line: their own name, family members' names, their phone number, email, UPI id, address fragments. It is never committed.
  - Scan every `*.sanitized.json`, case-insensitive.
  - Numbers are compared after removing spaces, dashes and `+91`.
  - Each name is also checked token by token, for every token of 4 characters or more.
  - Every hit is listed with file, element `n` and rule history.
  - **The task fails, with a non-zero exit, if any canary leaks.** Do not suppress or allowlist hits. A hit is a real finding (see DEC-016).
- **Public summary:** `evals/reports/sanitizer-summary.md` holds counts only (no raw text, no canary values). This one may be committed.
- **Synthetic adversarial fixtures:** commit about 15 hand-made `*.screen.json` files under `evals/fixtures/public/synthetic/`, each with a sidecar `*.expect.json` listing which tokens must not appear in the payload. They use invented PII only and cover:
  - every rule
  - Devanagari names
  - a name in a non-messaging app (the known gap)
  - a 10-digit number with spaces
  - a UPI handle
  - a password wrapper
  - a long message preview
  - a blocked app and a blocked screen

  Expected-gap cases are marked `"knownGap": true`. They appear in the report as **known gap** rather than pass, and are never hidden.

### 8. Fixture hygiene (docs only)
- `evals/README.md` gets the workflow: record → pull → report → review → (optional) move to `public/` after hand-checking that the sanitized payload and the raw screen contain nothing personal.
- Public fixtures come only from the apps listed in the architecture doc: Settings, Clock, Calculator, Play Store, Camera, Files and YouTube signed out.

### 9. Decision log
- **New entries:**
  - the audit trail, and that it is never serialized
  - screen-level blocks, with the DigiLocker rule pending
  - logcat-chunk capture instead of on-device files (keeps "zero bytes on disk")
  - canary scans that fail the build instead of being allowlisted
  - the "What Showhow sends" screen in release builds
- **Challenges log:** add an entry if any synthetic fixture exposes a real leak while building this spec.

## Boundaries — non-negotiable
- No network. The CI boundary grep is unchanged.
- The app writes nothing to disk, in any build. Captures go to logcat in debug builds only.
- Raw screen text never leaves the phone except through debug logcat capture, which needs a developer's USB connection and a debug build.
- `canaries.txt`, private fixtures, audits and the private report are never committed. Add any missing paths to `.gitignore` and add a CI check that fails if any of them are tracked.

## Out of scope
Any model or network call, Spec 03's egress layer, eval scoring, annotation tooling, voice.

If something here is ambiguous, write `NEEDS CLARIFICATION:` in a comment and continue, rather than inventing scope.

## Verify before you finish
Run these and report actual output:
1. `./gradlew assembleDebug testDebugUnitTest` passes; all Spec 01 tests are unchanged.
2. New unit tests:
   - the audit counts add up
   - every rule id appears for its synthetic case
   - `sanitize()` output is identical before and after this spec for the existing fixtures
   - a blocked screen returns `Blocked` from both the sanitizer and the engine
3. `./gradlew :app:sanitizerReport` runs over the synthetic fixtures. Paste the summary block and the canary section. Use a dummy `canaries.txt` with tokens that appear in the synthetic raw screens.
4. `python evals/tools/pull_captures.py --help` works, and its reassembly is unit-tested with split, missing-chunk and out-of-order cases.
5. CI fails if `evals/fixtures/private/` or `canaries.txt` is tracked.

Manual checks on the phone (the human runs these):
- [ ] WhatsApp chat list → sheet → "Check this screen": contact names show as `<ITEM_n>` in Sent; Screen vs sent shows the real names on the left with the `PERSONAL_ITEM` chip
- [ ] Settings → Check this screen: labels kept, nothing masked unnecessarily
- [ ] A UPI app → Check this screen shows Blocked, with no payload
- [ ] Record a full text-size run → pull → report: the trajectory has screens and clicks in order
- [ ] Write a real `canaries.txt`, record 5–10 screens across WhatsApp, Contacts, Messages and Settings, run the report: read every hit
- [ ] Release build: no capture output in logcat; the Sends screen still works

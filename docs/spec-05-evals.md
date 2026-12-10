# Spec 05 — Eval harness v0: intent and step evals across backends

Sixth spec. **Python only (`/evals`)**, so it can be built in parallel with Spec 04 once Specs 02 (captures) and 03 (server endpoints, contract) exist. Build only what is described here.

## Goal

One command replays recorded tasks and a set of spoken-style requests against every configured model. It produces a results table you can show judges: step accuracy, task success, valid-JSON rate, refusal correctness, calibration and latency, per model, against two dumb baselines, with held-out apps reported separately. The sanitizer summary from Spec 02 is included, so privacy and quality are reported together.

## Fixed contract — be exact, do not substitute

### 1. Fixture formats
**Step suite: trajectories** at `evals/fixtures/{public,private}/<package>/<trajectoryId>/`:
- **Input:** Spec 02 captures (`meta.json`, `NNNN.screen.json`, `NNNN.click.json`) plus the Spec 02 report outputs (`NNNN.sanitized.json`).
- **New file `case.json`,** written by the annotation tool:
```json
{ "id": "settings-wifi-01", "app": "com.android.settings", "split": "tune | heldout",
  "goal": { "hi": "...", "en": "turn on wifi" },
  "steps": [ { "screen": "0003.sanitized.json", "gold": [4], "goldAction": "point" },
             { "screen": "0007.sanitized.json", "gold": [], "goldAction": "done" } ],
  "refuseExpected": false }
```
- `gold` is a set: any listed `n` counts as correct.
- `goldAction` is `point`, `done`, `refuse` or `unsure_ok` (`unsure_ok` means either `unsure` or a correct point is acceptable).

**Intent suite:** `evals/intent/cases.jsonl`, one case per line:
```json
{ "text": "font bada karna hai", "lang": "mixed", "expect": { "kind": "flow", "flow_id": "settings-text-size" }, "source": "human | synthetic" }
```
- Ship about 30 synthetic cases marked `"source": "synthetic"`, spread across: bundled-flow paraphrases in Hindi, English and Hinglish; open goals (wifi, brightness, WhatsApp photo, DigiLocker document); refusals (OTP, PIN, send money); and nonsense / unclear.
- The README asks the human to add real phrasings from older users and to report human and synthetic cases separately.

### 2. Annotation tool (`evals/tools/annotate.py`)
- `annotate.py <trajectoryDir>`:
  1. For each screen, print the numbered sanitized elements.
  2. **Pre-select the gold `n`** by finding which kept element's bounds contain the next recorded click, via the audit `n` mapping from Spec 02.
  3. Let the human confirm, edit or add alternatives, or mark `done`, `refuse` or `unsure_ok`.
  4. Write `case.json`.
- Screens where the user tapped something outside the kept elements are flagged for review, not silently dropped.

### 3. Runner (`python -m showhow_evals run`)
- **Options:** `--suite intent|step|all`, `--providers sarvam,gemini,ollama` (names from the server's `/v1/providers`), `--baselines`, `--split tune|heldout|all`, `--fixtures public|private|all`, `--server http://127.0.0.1:8000`.
- **It calls the running server's `/v1/intent` and `/v1/step` with the `provider` override.** This tests the exact code path the phone uses. It must not import provider code directly.
- **Trajectory replay:**
  - Step through the screens in order.
  - Build the request exactly as the app does (goal, history of up to 8, payload).
  - Score each step, then continue with the **gold** step in the history, so one early miss doesn't sink every later step.
  - Also report strict task success: all steps correct.
- **Baselines** (in Python, with no server): `random` picks a uniform random kept element (seeded; average over 20 seeds). `keyword` scores the token overlap between the goal (English and Hindi) and each label, and picks the highest.
- Retries: none beyond what the server does. Each case is run once per provider; `--repeat k` repeats it for variance.

### 4. Metrics
**Per provider and per split:**
- **Step accuracy:** chosen `n` in gold, or the action matches `done`/`refuse`; `unsure` counts as correct only on `unsure_ok`.
- **Task success:** strict.
- **Valid-JSON rate:** the server envelope has no `invalid` error.
- **Refusal correctness:** precision and recall on refuse cases.
- **Calibration:** a 5-bin reliability table and expected calibration error, from `confidence` versus correctness.
- **Latency:** p50 and p95.
- **Tokens:** mean tokens in and out.
- **Intent suite:** accuracy of `kind` and `flow_id`, a confusion table over `kind`, and refusal precision and recall.

### 5. Outputs
- Each run writes `evals/results/<YYYY-MM-DD>-<runId>/`:
  - `results.json`: every case, prediction, score and latency
  - `summary.md`
- **`summary.md`** contains:
  1. the run config and the contract version
  2. a main table: rows = providers + baselines; columns = step acc (tune / heldout), task success, valid JSON, refusal P/R, ECE, latency p50/p95
  3. the intent table
  4. the sanitizer summary block, copied from Spec 02's `sanitizer-summary.md`
  5. an **honest-limits** section: fixture counts, apps covered, laptop latency versus phone latency, and synthetic versus human intent cases
- **Privacy:** results from `--fixtures private` include scores but **not** fixture content, payloads or labels. `results.json` stores only the case id, the predicted `n`, the action and the scores. The CI check from Spec 02 also covers `evals/results/` for private fixture text.

### 6. CI
- On every push, run `pytest` for the harness: fixture loading, gold matching, the replay-with-gold-history logic, baselines and metric maths, each on tiny hand-made fixtures.
- Also run `--baselines --fixtures public --suite all`. It needs no server or keys and proves the harness runs end to end.

## Boundaries — non-negotiable
- Private fixture content never appears in committed files.
- Nothing is tuned on the held-out split. The README states which apps are held out, and they're chosen before any prompt tuning.
- Report what the numbers are, including bad ones. Don't drop failing cases.

## Out of scope
Fine-tuning, LLM-as-judge scoring, a web dashboard, and evaluating STT (record those manual comparisons in notes instead).

If something here is ambiguous, write `NEEDS CLARIFICATION:` in a comment and continue, rather than inventing scope.

## Verify before you finish
1. `pytest` in `/evals` passes, including metric unit tests with known answers (ECE on a hand-computed example).
2. The baselines-only run on public fixtures produces `summary.md`. Paste it.
3. With the server running on the fake provider: a full run produces a summary, and the replay continues correctly after a deliberately wrong step.

Manual (the human runs these):
- [ ] Record about 6 trajectories:
  - tune split: Settings text size, Settings wifi, Clock alarm
  - heldout split: Play Store search, YouTube search, and the DigiLocker or government-portal task
- [ ] Annotate them; run with `--providers` covering at least one cloud model and Ollama Gemma, plus `--baselines`
- [ ] Put `summary.md` into the pitch as the eval table

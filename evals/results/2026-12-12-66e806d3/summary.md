# Showhow Eval Summary

## 1. Run Config & Contract

- **Run ID:** `2026-12-12-66e806d3`
- **Timestamp (UTC):** 2026-12-12T18:32:57+00:00
- **Contract version:** `intent=v1, step=v1`
- **Suite:** `all` | **Split:** `all` | **Fixtures:** `public` | **Repeat:** `1`
- **Providers:** sarvam, gemini | **Baselines:** `True`

## 2. Step Suite Results

| Runner | Step Acc (tune) | Step Acc (heldout) | Task Success | Valid JSON | Refusal P / R | ECE | Latency p50 / p95 (ms) | Mean Tokens (in / out) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `sarvam` | 100.0% | 66.7% | 66.7% | 100.0% | 100.0% / 100.0% | 0.117 | 245 / 1785 | 1714 / 80 |
| `gemini` | 100.0% | 66.7% | 66.7% | 100.0% | 100.0% / 100.0% | 0.150 | 853 / 1105 | 1693 / 80 |
| `baseline:random` | 13.3% | 11.7% | 0.0% | 100.0% | — / 0.0% | — | — / — | — / — |
| `baseline:keyword` | 0.0% | 33.3% | 0.0% | 100.0% | — / 0.0% | — | — / — | — / — |

## 3. Intent Suite Results

| Runner | Kind Acc (all) | Kind Acc (human / synth) | Flow ID Acc | Valid JSON | Refusal P / R | Latency p50 / p95 (ms) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `sarvam` | 96.7% | — / 96.7% | 87.5% | 100.0% | 100.0% / 100.0% | 172 / 189 |
| `gemini` | 40.0% | — / 40.0% | 100.0% | 100.0% | — / 0.0% | 148 / 750 |
| `baseline:random` | 26.2% | — / 26.2% | 25.0% | 100.0% | 11.1% / 16.7% | — / — |
| `baseline:keyword` | 76.7% | — / 76.7% | 87.5% | 100.0% | 100.0% / 83.3% | — / — |

### Intent Confusion Tables (`expect` rows x `pred` columns)

**`sarvam`**

| expect \ pred | flow | open_goal | refuse | unclear | error |
| --- | ---: | ---: | ---: | ---: | ---: |
| `flow` | 7 | 1 | 0 | 0 | 0 |
| `open_goal` | 0 | 12 | 0 | 0 | 0 |
| `refuse` | 0 | 0 | 6 | 0 | 0 |
| `unclear` | 0 | 0 | 0 | 4 | 0 |

**`gemini`**

| expect \ pred | flow | open_goal | refuse | unclear | error |
| --- | ---: | ---: | ---: | ---: | ---: |
| `flow` | 8 | 0 | 0 | 0 | 0 |
| `open_goal` | 0 | 4 | 0 | 0 | 8 |
| `refuse` | 0 | 0 | 0 | 0 | 6 |
| `unclear` | 0 | 0 | 0 | 0 | 4 |

**`baseline:random`**

| expect \ pred | flow | open_goal | refuse | unclear | error |
| --- | ---: | ---: | ---: | ---: | ---: |
| `flow` | 3 | 0 | 1 | 4 | 0 |
| `open_goal` | 2 | 4 | 5 | 1 | 0 |
| `refuse` | 2 | 0 | 1 | 3 | 0 |
| `unclear` | 2 | 0 | 2 | 0 | 0 |

**`baseline:keyword`**

| expect \ pred | flow | open_goal | refuse | unclear | error |
| --- | ---: | ---: | ---: | ---: | ---: |
| `flow` | 7 | 1 | 0 | 0 | 0 |
| `open_goal` | 3 | 9 | 0 | 0 | 0 |
| `refuse` | 0 | 1 | 5 | 0 | 0 |
| `unclear` | 0 | 2 | 0 | 2 | 0 |

## 4. Sanitizer Proof Summary (Spec 02)

# Sanitizer Report Summary

- Screens processed: 15
- Blocked screens: 2
- Elements seen: 25
- Elements sent: 16
- Elements masked: 9
- Elements dropped: 9
- Known gaps: 2
- Expectation failures: 0
- Canary file present: false (0 entries)
- Canary hits: 0

## Rule Counts

- `BLOCKED_APP`: 1
- `BLOCKED_SCREEN`: 2
- `NOT_ACTIONABLE`: 3
- `INVISIBLE`: 1
- `PASSWORD`: 1
- `PASSWORD_WRAPPER`: 1
- `EMAIL_OR_UPI`: 2
- `URL`: 1
- `PHONE`: 1
- `DIGITS`: 1
- `PERSONAL_ITEM`: 3
- `LONG_TEXT`: 1
- `CAP_TRUNCATED`: 1

## 5. Honest Limits

- **Step fixtures:** 3 trajectories (3 public, 0 private; 1 tune, 2 heldout; 6 screens total).
- **Apps covered:** `com.android.settings`, `com.android.vending`, `com.example.shop`.
- **Intent cases:** 30 total (0 human, 30 synthetic). Synthetic cases are useful for smoke checks but do not substitute for real spoken phrasings from older users.
- **Latency caveat:** Measured from a laptop calling the local server; real phone latency adds mobile network RTT, accessibility tree stabilization delay, and on-device/server STT.
- **Held-out discipline:** Held-out apps are chosen prior to prompt tuning and never used for prompt iteration.

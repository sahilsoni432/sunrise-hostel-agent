# Task 2: ShopNow Incident Routing (n8n)

This workflow tells a non-technical front-desk agent which team should handle a production incident and what to do first. It is built in n8n Cloud with an AI Agent that looks up a Google Sheets Team Directory.

## Workflow

1. `When clicking 'Execute workflow'` (Manual Trigger)
2. `Incident input` (Set: `error_summary`, `specific_error`, `users_affected`, `minutes_since_start`)
3. `Redact sensitive text` (Code)
4. `Enrich: severity and urgency` (Code)
5. `Incident Routing Agent` (AI Agent; Groq Chat Model `openai/gpt-oss-120b`, temperature `0.2`; `Team Directory` Google Sheets Tool, Get Row(s); Structured Output Parser)
6. `Read Team Directory (check)` (Google Sheets)
7. `Validate decision` (Code)
8. `Format final answer` (Code)

## Node responsibilities

| Node | What it does | Why |
|---|---|---|
| Redact sensitive text (Code) | Redacts the four incident fields and reports redaction types and count. | Prevents sensitive input from reaching the model while retaining useful short codes. |
| Enrich: severity and urgency (Code) | Estimates affected users and elapsed minutes, then assigns severity and urgency hints. | Gives the agent a consistent impact and time signal. |
| Incident Routing Agent | Looks up the Team Directory and returns a structured routing recommendation. | Matches the report to team ownership and symptoms, then recommends an initial action and customer message. |
| Validate decision (Code) | Checks directory membership, contacts, severity, action, tone, and redacted text; corrects defined failures. | Enforces directory and response rules in code rather than relying on another model call. |
| Format final answer (Code) | Creates the plain-text recommendation and check summary. | Gives the front desk a clear, copyable response. |
| Read Team Directory (check) (Google Sheets) | Reads the directory rows after the agent response. | Supplies source-of-truth contacts and channels to validation. |

## Guardrails and thresholds

- **Redaction happens before the agent** on `error_summary`, `specific_error`, `users_affected`, and `minutes_since_start`. It masks emails, 13–19 digit card-like numbers (optionally separated by single spaces or dashes), 10–12 digit phone numbers (optional leading `+`, with spaces, dashes, dots, or parentheses), and remaining runs of 9 or more digits. A token must have 16 or more `[A-Za-z0-9_-]` characters, at least one letter and digit, and at least one of: mixed case, a known key prefix (`sk_`, `pk_`, `rk_`, `gsk_`, `ghp_`, `gho_`, `github_pat_`, `xoxb-`, `xoxp-`, `AIza`, `AKIA`, `ASIA`), only hex characters or hyphens, or 32 or more characters. Short error codes such as `ERR_PAYMENT_DECLINED_402`, order IDs, and `yyyy-mm-dd` dates (optionally followed by `hh:mm`) remain because they help routing. The agent prompt uses the Enrich node's fields, so unredacted input does not reach the model.
- **Severity hint:** fewer than 50 users is low; 50–499 is medium; 500 or more is high; unknown impact is medium. Payment and availability signals (`payment`, `checkout`, `charged`, `refund`, `card`, `site down`, `outage`, `not loading`) and HTTP-style 500/503 signals raise severity one level, capped at high. Scale drives impact; money and outages can hurt more per customer.
- **Urgency:** fewer than 15 minutes is new; 15–59 is ongoing; 60 or more is prolonged; unknown is ongoing. The parser understands durations including `2 hours`, `1h30`, and `half an hour`.
- **Validation (seven checks, all in code):**
  1. `team_in_directory` — an unknown primary team is not guessed; status becomes `needs_review`.
  2. `contact_from_sheet` — a contact or escalation-channel mismatch is replaced with the Team Directory value.
  3. `additional_team_valid` — `none` passes; a valid team's contact and channel are corrected from the sheet; an unknown additional team and its contact fields become `none`.
  4. `severity_consistent` — an invalid level is replaced with the incident hint; a valid level changed by the agent is retained with a warning and `passed_with_warning`.
  5. `first_action_fits_severity` — a failing action is replaced with the severity template.
  6. `tone_matches_urgency` — a failing customer message is replaced with the urgency template.
  7. `no_redacted_text` — redaction placeholders in either message cause the corresponding template to be used.

  Statuses are `passed`, `passed_with_warning`, `corrected`, and `needs_review`.

## Team Directory

The spreadsheet is **ShopNow Support Data**, tab **Team Directory**. Its columns are `team`, `owns`, `typical_symptoms_reported`, `on_call_contact`, and `escalation_channel`.

| Team | Owns | Typical symptoms reported | On-call contact | Escalation channel |
|---|---|---|---|---|
| Payments backend *(from assignment)* | Payment processing, checkout, refunds | Checkout fails or errors at payment step; card payments declined; charged twice; refund not received; order stuck at payment | payments-oncall@shopnow.example | #payments-oncall |
| Catalog and search *(from assignment)* | Product listings, search, recommendations | Search returns nothing or wrong results; products missing or wrong price or image; recommendations look broken | catalog-oncall@shopnow.example | #catalog-search |
| Orders and fulfilment *(added)* | Order status, shipping, delivery, returns | Order not showing in account; wrong or missing items; delivery delayed or tracking not updating; return or exchange stuck | orders-oncall@shopnow.example | #orders-fulfilment |
| Accounts and login *(added)* | Sign-up, login, passwords, customer profiles | Cannot log in; password reset email not arriving; account locked; verification code not received | accounts-oncall@shopnow.example | #accounts-login |
| Platform and infrastructure *(added)* | Website and app availability, speed, outages | Site or app down or not loading; pages very slow; errors on every page; 500 or 503 errors | platform-oncall@shopnow.example | #platform-incidents |

## Sample runs

| Input summary | Redacted | Severity / urgency | Team (+ additional) | Checks |
|---|---|---|---|---|
| [Checkout fails at payment; a customer reports a duplicate charge](outputs/run-1-payments-high.json) | Email, phone, and card number replaced with `[REDACTED_EMAIL]`, `[REDACTED_PHONE]`, and `[REDACTED_NUMBER]` | HIGH / ONGOING | Payments backend | 7 of 7 passed |
| [Search returns no results; product pages show incorrect prices](outputs/run-2-search-medium.json) | No sensitive values found | MEDIUM / NEW | Catalog and search | 7 of 7 passed |
| [Customers cannot log in; reset emails or verification codes do not arrive](outputs/run-3-login-low.json) | Callback phone replaced with `[REDACTED_PHONE]` | LOW / NEW | Accounts and login | 7 of 7 passed |
| [Site-wide slowness and errors; checkout does not load](outputs/run-4-outage-high-prolonged.json) | Access key replaced with `[REDACTED_TOKEN]` | HIGH / PROLONGED | Platform and infrastructure (+ Payments backend) | 7 of 7 passed |

All four saved runs passed all seven checks. The Task 2 demo video (`videos/Task2_ShopNowIncidentRouting_SahilSoni.mp4` in the submission folder; not in Git) also shows the correction path: the agent's output is pinned to a fake answer with an invented contact, a wrong channel and a vague first action, and validation replaces all three from the sheet with status `corrected`. A live run caught the vague action “Contact the on-call now and post in the escalation channel.”, replaced it with the severity template, and prompted a tighter system message requiring the exact contact and channel.

## Import and run

1. In n8n, select **Import from file** and choose `incident-routing.workflow.json`.
2. Create the Google Sheet above, then add a Google Sheets credential and a Groq credential. Alternatively, replace the chat model with another tool-calling model.
3. Select credentials on the `Groq Chat Model`, `Team Directory`, and `Read Team Directory (check)` nodes.
4. Set the sheet in both `Team Directory` and `Read Team Directory (check)`; the export uses the placeholder `YOUR_GOOGLE_SHEET_ID`.
5. Edit the values in `Incident input`, execute the workflow, and read `Format final answer`.

## Code and tests

`code/*.js` contains the exact JavaScript used in the four Code nodes. Run `npm test` from `n8n/`; the package script uses Node's built-in test runner (`node --test`). `scripts/sanitize-workflow.js` removes node credential references, replaces the sheet ID with a placeholder, removes instance metadata, and verifies the exported JSON. The workflow export contains no credentials, as allowed by the trainer.

## Success criteria

- [x] Runs end-to-end without errors: all 11 nodes executed in each of the four saved runs (outputs/run-1 to run-4).
- [x] Clear recommendation, not a list of options: one primary team, at most one additional team, one first action and one customer message, enforced by the system message and the structured output; see final_answer in each output.
- [x] Team and contact details come from the sheet, not the model's imagination: the agent reads them with the Team Directory tool, and Validate decision re-reads the sheet and corrects any contact or channel that differs (contact_from_sheet check).
- [x] Emails, phone numbers and long token-like strings never reach the agent: Redact sensitive text runs before the agent and the agent prompt uses only the redacted fields; runs 1, 3 and 4 show [REDACTED_EMAIL], [REDACTED_PHONE], [REDACTED_NUMBER] and [REDACTED_TOKEN].
- [x] A non-technical reader understands the output in under 30 seconds: Format final answer produces about ten plain-text lines (severity, team, contact, channel, first action, customer message, checks), with no jargon in the action or the customer message.

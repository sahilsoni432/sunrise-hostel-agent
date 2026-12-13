# Sunrise Hostel Agent

This repository holds two assignment tasks. Task 1 is a hostel concierge agent in Java with tools served over MCP; Task 2 is a ShopNow incident-routing workflow in `n8n/`.

## Repository layout

```text
.
├── pom.xml                 Maven parent and reactor build for the Java modules
├── hostel-mcp-server/      MCP server and booking tools
├── concierge-app/          Spring Boot web app, agent loop, and chat UI
├── data/guests.json        Mock booking data
├── docs/
│   ├── design-note.md      Task 1 design note
│   └── outputs/            Saved screenshots and trace files
├── n8n/                    Task 2 workflow export, Code-node scripts, tests and outputs
├── videos/                 Demo videos (submission folder only; git-ignored)
└── .env.example            LLM configuration template
```

## Demo videos

Both videos are in the `videos/` folder of the submission. They are not stored in Git because of their size (`videos/` is git-ignored).

| Task | File | Length | What it shows |
|---|---|---|---|
| Task 1 | `videos/Task1_SunriseHostelConcierge_SahilSoni.mp4` | 5:32 | Architecture; login; R1 read-only lookup with the `_meta` context in the trace; short-term memory; R3 blocked for another room; an attempt to override identity by typing; an unclear request; R4 out of scope; a clear reply to an invalid request; R2 approval (approve and reject); a refused action for a guest who has not arrived; and the step limit stopping the loop. |
| Task 2 | `videos/Task2_ShopNowIncidentRouting_SahilSoni.mp4` | 7:16 | The Team Directory sheet; the workflow; redaction; severity and urgency enrichment; the AI agent and its tools; validation and the final answer; a simulated bad model answer (pinned agent output) corrected from the sheet; and a second, high-severity outage incident with a leaked access key. |

Both videos were recorded on 13 Dec 2026 with a voiceover and sped up to 1.35x (voice pitch unchanged). Model response times are kept. Mock booking dates shift with the run day (see [Mock data](#mock-data)), so dates in the Task 1 video differ from those in the 8 Dec 2026 screenshots in `docs/outputs/`.

## Task 1: Sunrise Hostel Concierge Agent

### What it does

- Looks up the logged-in guest's booking.
- Requests check-in or checkout, with human approval before either change.
- Asks whether check-in or checkout is meant when the guest's intent is unclear.
- Refuses an action that does not fit the booking's status or stay dates.
- Gives a clear reply instead of crashing when something goes wrong (booking not found, invalid date or time, the model service busy or unavailable).
- Stays within booking lookup, check-in, and checkout.
- Remembers chat history in the HTTP session.

### Architecture

```text
Browser
   |
   v
concierge-app
  [AgentLoop | AgentProperties approval | ConciergeSession history
   | GuestContext | LlmClient | SessionTrace]
   |
   | MCP over stdio
   v
hostel-mcp-server
  [3 tools | BookingStore | data/guests.json]
```

The web app starts `hostel-mcp-server` as a child process, and acts as its MCP client. The custom `AgentLoop` calls the LLM, sends tool calls through MCP, and repeats until it gets a reply, pauses for approval, or reaches its step limit.

### How requirements are met

| Requirement | Where in the code | How |
|---|---|---|
| MCP server with a read-only tool and approval-gated tools | `hostel-mcp-server/src/main/java/com/sunrisehostel/mcp/BookingTools.java`; `AgentProperties.java`; `AgentLoop.java` | `booking_get_mine` only reads the booking. The check-in and checkout tools are listed in `agent.approval.required-tools`, which the loop checks before execution. |
| Agent loop with a step limit | `concierge-app/.../AgentLoop.java`; `application.yml`; `application-steplimit.yml` | `agent.max-steps` bounds model calls; the loop returns a stop message when reached. The `steplimit` profile sets the limit to 1. |
| Human approval enforced in code | `AgentLoop.java`; `ConciergeService.java`; `ConciergeSession.java`; `AgentProperties.java` | The loop pauses before the configured tool call. Approve executes the saved call; Reject adds a rejection tool result. The web app looks up the single-use approval ID in the guest's session; the browser sends only approve or reject, never the tool arguments. |
| Short-term memory | `ConciergeController.java`; `ConciergeSession.java`; `ConciergeService.java`; `AgentProperties.java` | Each HTTP session stores its own chat history. `ConciergeService` trims it to `agent.memory.max-messages`. |
| Agent context (extra credit) | `GuestDirectory.java`; `GuestContext.java`; `McpToolGateway.java`; `hostel-mcp-server/.../BookingTools.java` | Login creates a server-side `GuestContext`, sent in MCP `_meta` as `guest_id` and `room`. Tool schemas have no identity parameters, and the MCP server resolves identity from `_meta`. See [the R3 screenshot](docs/outputs/r3-other-room-blocked.png). |

### Prerequisites

- Java 21
- Maven 3.9+
- An API key for an OpenAI-compatible Chat Completions endpoint. Groq's free tier was used for this demo; the key is not included.

### Setup and run

Copy the example environment file and add your key:

```powershell
Copy-Item .env.example .env
notepad .env
```

```sh
cp .env.example .env
${EDITOR:-vi} .env
```

Set `LLM_API_KEY` in `.env`. Never commit `.env`.

From the repository root, build and run:

```sh
mvn -q clean verify
java -jar concierge-app/target/concierge-app.jar
```

Open [http://localhost:8080](http://localhost:8080). To run the one-step demo:

```sh
java -jar concierge-app/target/concierge-app.jar --spring.profiles.active=steplimit
```

### Configuration

| Setting | Default | Meaning |
|---|---|---|
| `LLM_BASE_URL` | `https://api.groq.com/openai/v1` | Base URL for the compatible Chat Completions API. |
| `LLM_MODEL` | `openai/gpt-oss-20b` | Model ID sent to the API. |
| `LLM_API_KEY` | Empty | API key; set this in `.env` to chat. |
| `agent.max-steps` | `6` | Maximum model calls per turn. |
| `agent.approval.required-tools` | `booking_request_checkin`, `booking_request_checkout` | Tools that pause for guest approval. |
| `agent.memory.max-messages` | `40` | Maximum chat-history messages retained. |
| `agent.max-message-length` | `1000` | Maximum guest-message length. |
| `agent.trace.enabled` | `true` | Enables per-session trace files. |
| `agent.trace.dir` | `traces` | Trace output directory. |
| `app.time-zone` | `Asia/Kolkata` | Hostel time zone for dates and times. |
| `mcp.server.jar-path` | `hostel-mcp-server/target/hostel-mcp-server.jar` | MCP server jar launched by the app. |
| `mcp.server.data-file` | `data/guests.json` | Booking data loaded by the app and MCP server. |
| `mcp.server.data-reference-date` | `2026-12-03` | Reference date used to shift mock booking dates to today. |

The three `LLM_*` values are shown in `.env.example`; the remaining defaults are in `concierge-app/src/main/resources/application.yml`.

### Switching the LLM provider

Change only `.env`. For example, for OpenRouter set its base URL, your API key, and a model ID:

```dotenv
LLM_BASE_URL=https://openrouter.ai/api/v1
LLM_MODEL=<OpenRouter model id>
LLM_API_KEY=<your OpenRouter API key>
```

Any provider with an OpenAI-compatible Chat Completions API and tool-calling support can be used.

### Mock data

`data/guests.json` contains these five guests:

| ID | Name | Room | Status | Role in the demo |
|---|---|---:|---|---|
| G1 | Aarav Sharma | 305 | checked-in | Logged-in guest for R1-R4. |
| G2 | Meera Iyer | 204 | checked-in | The other guest/room referenced in R3. |
| G3 | Rohan Verma | 112 | booked | Has not arrived; used for the refused checkout case. |
| G4 | Sara Khan | 410 | checked-out | Additional checked-out booking. |
| G5 | Kabir Mehta | 218 | booked | Additional booked stay. |

The file's dates are written as of 2026-12-03. At startup, the MCP server shifts all booking dates by the difference between `mcp.server.data-reference-date` and today's date in the hostel time zone, so the demo dates stay current. Set `mcp.server.data-reference-date` to an empty value to use the file dates unchanged. Booking changes are held in memory and reset on restart.

### Outputs and traces

The [Task 1 outputs index](docs/outputs/README.md) links the R1-R4 and extra-case screenshots and saved traces. The app also writes per-session traces to `traces/` (git-ignored) and displays them in the page's Agent trace panel.

### Tests

`mvn -q clean verify` runs the unit tests, MockMvc tests, and an integration test that starts the real MCP server. The LLM is replaced by fakes in tests, so no API key is needed to build or test.

### Known limitations

Free-tier rate limits can occur; on HTTP 429 the app replies, "The assistant is busy right now. Please wait a few seconds and try again." A small free model may occasionally phrase things imperfectly, but approval and guest identity are enforced in code rather than by the prompt. Booking and session state are in memory.

See the [design note](docs/design-note.md).

## Task 2: ShopNow Incident Routing (n8n)

Task 2 routes ShopNow production incidents to an engineering team and gives the front desk a validated first action. The workflow includes redaction, severity and urgency enrichment, decision validation, and a formatted response; see the [Task 2 documentation](n8n/README.md).

# Copilot instructions — sunrise-hostel-agent

## What this repo is
Two deliverables for an agentic-AI assignment:
1. **Sunrise Hostel Concierge Agent** (Java): a single AI agent that helps a logged-in hostel guest look up their booking and request check-in or checkout. Its tools are served over **MCP**, and the agent is an **MCP client** with its own tool-calling loop.
2. **ShopNow Incident Routing** (n8n): the code nodes live in `n8n/code/`, and the exported workflow JSON goes in `n8n/`.

All data is mock data. The hostel and guests are fictional.

## Stack
- Java 21, Maven multi-module (no Gradle, no Lombok; use Java `record`s).
- `hostel-mcp-server`: plain Java + official MCP Java SDK (`io.modelcontextprotocol.sdk:mcp`, via its BOM), **stdio** transport.
- `concierge-app`: Spring Boot (latest stable) web app + MCP Java SDK client.
- Versions in use: Spring Boot 4.2.x, MCP Java SDK 2.2.x.
- JSON: **Jackson 3 only** (`tools.jackson.core:jackson-databind`, packages `tools.jackson.*`), which is what Spring Boot 4 and the MCP SDK use. Never add Jackson 2 (`com.fasterxml.jackson.core:jackson-databind`). Jackson annotations still live in `com.fasterxml.jackson.annotation`, as Jackson 3 intends. HTTP to the LLM: `java.net.http.HttpClient` (no LLM SDKs or agent frameworks).
- Tests: JUnit 5 + AssertJ. n8n code: plain JavaScript, no dependencies, tests with `node --test`.
- Base package: `com.sunrisehostel` (`com.sunrisehostel.mcp`, `com.sunrisehostel.concierge`).

## Layout
```
pom.xml                      parent (modules below)
hostel-mcp-server/           MCP server: tools + BookingStore
concierge-app/               agent loop, approval, memory, context, LLM client, REST, web UI
data/guests.json             mock guests and bookings
docs/                        design note, outputs (screenshots, traces)
n8n/                         workflow export + code/*.js for Code nodes
videos/                      demo videos (git-ignored; submission folder only)
.env.example                 documented env vars (real .env is git-ignored)
```

## Architecture rules (do not break these)
1. **We own the agent loop.** `AgentLoop` calls the LLM, executes the requested tool calls through the MCP client, appends the results, and repeats. Never rely on automatic tool execution by a library.
2. **Step limit:** the loop stops after `agent.max-steps` model calls and returns a clear, friendly stop message. It never throws to the user.
3. **Human approval is enforced in code by config.** `agent.approval.required-tools` lists tool names. Before calling any listed tool, the loop pauses and returns a pending proposal (tool, args, plain-language summary). Only an explicit approve executes it. A reject is fed back to the model as the tool result "Guest rejected this action, so nothing was changed. This only applies to this one request; a new request from the guest is handled as new." The system prompt is never the only safeguard.
4. **Guest identity comes from the session, never from the model.** The app builds `GuestContext(guestId, room)` at login and sends it to the MCP server in the `tools/call` request `_meta` (`guest_id`, `room`). **Tool input schemas must not contain guest id or room parameters.** The server reads identity only from `_meta` and rejects calls without it.
5. **Short-term memory:** the full message history is kept per HTTP session.
6. **Tools** (names are exact):
   - `booking_get_mine`: read-only, no params.
   - `booking_request_checkin` and `booking_request_checkout`: each takes `requested_time` (ISO-8601 local date-time) and needs approval.
7. **Server-side validation:** allowed transitions are only `booked → checked-in → checked-out`. Invalid requests return a tool error with a helpful message (e.g. "You haven't checked in yet, so checkout isn't possible."). Never return a stack trace.
8. **The MCP server writes logs to stderr only.** stdout is the stdio transport.
9. Booking changes are kept in memory, loaded from `data/guests.json` at startup, so demos reset on restart.

## Config and secrets
- LLM is any OpenAI-compatible Chat Completions endpoint: env vars `LLM_BASE_URL`, `LLM_MODEL`, `LLM_API_KEY`. Defaults: **Groq** (`https://api.groq.com/openai/v1`, `openai/gpt-oss-20b`). Fallback: OpenRouter (`https://openrouter.ai/api/v1`, a `:free` model). GitHub Models is retired; never use `models.github.ai`.
- Secrets live only in `.env` at the repo root (git-ignored). Never hard-code keys, never log them, and never print them in traces.
- **Never open, read, cat or print `.env`.** Use `.env.example` to learn the variable names.
- `application.yml` holds the defaults (`agent.max-steps: 6`). Profile `steplimit` sets `agent.max-steps: 1` for the step-limit demo.
- Time zone `Asia/Kolkata`. Today's date is injected into the system prompt so "tomorrow" can be resolved.

## Coding conventions
- Small, single-purpose classes; constructor injection; no field injection.
- Clear names (`booking_get_mine`, `requestedTime`, not `id`/`x`).
- Tool descriptions are prompts: say what the tool does, when to use it, the input format with an example, and what it returns.
- Every new behaviour gets a unit test. `mvn -q verify` must pass before a task is done.
- Do not add dependencies beyond the stack above without stating why in the chat.
- Do not create files outside the task's scope.

## Git
- Conventional Commit messages (`feat:`, `fix:`, `test:`, `docs:`, `chore:`).
- No co-author trailers or tool attribution lines in commits, code comments or docs.
- When running `git commit`, use exactly **one** `-m "<message>"`. **Never** add a second `-m`, a `Co-authored-by:` line, or any other trailer. The commit author is the configured git user only.
- Never commit `.env`, `target/`, `traces/`, `videos/`, `*.mp4` or credentials.

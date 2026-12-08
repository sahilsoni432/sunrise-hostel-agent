# Design note: Sunrise Hostel Concierge Agent

## Why this is an agent and not a chatbot

A chatbot produces text. This agent chooses a tool, calls it, reads the result, and decides its next step, repeating until it can answer. `AgentLoop` selects among `booking_get_mine`, `booking_request_checkin`, and `booking_request_checkout`. The last two can change the in-memory booking when approved and valid. Its choices are constrained by code: configured tools require approval, identity comes from the session, and the MCP server checks status and stay dates. For R1, the first model step calls `booking_get_mine`; the result is added to history, and the second produces the answer. The [R1 screenshot](outputs/r1-lookup.png) and trace show this two-step exchange.

## Where the loop runs

The server-side Java loop is our `AgentLoop` in `concierge-app`, not in the LLM provider or an agent framework. Each step is one model call: it sends history and MCP tool definitions to `ChatModel.complete`. It executes allowed calls through `McpToolGateway` (MCP over stdio to child `hostel-mcp-server`), appends results to history, and repeats. `agent.max-steps` caps model calls per request; on reaching it, the loop returns a stop message. The `steplimit` profile sets the cap to 1, as shown in [steplimit-stop.png](outputs/steplimit-stop.png). After approval, `AgentLoop.resume` gets a fresh step budget. `SessionTrace` records per-session events and writes JSONL when tracing is enabled.

## How approval is enforced in code

`agent.approval.required-tools` names the gated tools. Before executing each requested call, `AgentLoop` checks this list. For a gated call it pauses without calling MCP and returns a `PendingApproval` (tool, arguments, summary, single-use ID) to `ConciergeService`, which stores it in the guest's `ConciergeSession` and returns an approval card. Later calls in that model response receive a `Not run` tool result. On approval, `ConciergeService` validates the ID against the session's pending approval and `AgentLoop.resume` executes the stored call; Reject feeds a rejection message back as a tool result. The browser sends the approval ID and approve/reject decision, never tool arguments. The system prompt explains approval, but enforcement is in code. As a second guard, `BookingStore` permits only `booked -> checked-in -> checked-out` transitions and checks requested dates against the stay. `BookingTools` gets guest ID and room only from MCP `_meta`; the [R3 screenshot](outputs/r3-other-room-blocked.png) shows this context blocking a request for another room.

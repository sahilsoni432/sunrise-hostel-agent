package com.sunrisehostel.concierge.agent;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.sunrisehostel.concierge.config.AgentProperties;
import com.sunrisehostel.concierge.llm.ChatMessage;
import com.sunrisehostel.concierge.llm.ChatModel;
import com.sunrisehostel.concierge.llm.LlmException;
import com.sunrisehostel.concierge.llm.LlmResponse;
import com.sunrisehostel.concierge.llm.ToolCall;
import com.sunrisehostel.concierge.mcp.ToolGateway;
import com.sunrisehostel.concierge.mcp.ToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class AgentLoop {

    private static final Logger LOGGER = LoggerFactory.getLogger(AgentLoop.class);
    private static final String LLM_ERROR_REPLY =
            "Sorry, I couldn't reach the assistant service right now. Please try again in a moment.";
    private static final String LLM_RATE_LIMIT_REPLY =
            "The assistant is busy right now. Please wait a few seconds and try again.";
    private static final String APPROVED_TOOL_FALLBACK_SUFFIX =
            " (The assistant is busy right now, so this is the direct result from the booking system.)";
    private static final String INVALID_ARGUMENTS_REPLY = "Invalid tool arguments. Send a JSON object.";
    private static final String REJECTED_TOOL_RESULT =
            "Guest rejected this action, so nothing was changed. This only applies to this one request; "
                    + "a new request from the guest is handled as new.";

    private final ChatModel chatModel;
    private final ToolGateway toolGateway;
    private final AgentProperties agentProperties;
    private final ObjectMapper objectMapper;

    public AgentLoop(
            ChatModel chatModel,
            ToolGateway toolGateway,
            AgentProperties agentProperties,
            ObjectMapper objectMapper) {
        this.chatModel = chatModel;
        this.toolGateway = toolGateway;
        this.agentProperties = agentProperties;
        this.objectMapper = objectMapper;
    }

    public AgentTurn run(List<ChatMessage> history, GuestContext context) {
        Objects.requireNonNull(history, "history");
        Objects.requireNonNull(context, "context");
        return runSteps(history, context, null);
    }

    public AgentTurn resume(
            List<ChatMessage> history,
            GuestContext context,
            PendingApproval pending,
            boolean approved) {
        Objects.requireNonNull(history, "history");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(pending, "pending");

        LOGGER.info(
                "approval {} {} {}",
                pending.approvalId(),
                pending.toolName(),
                approved ? "approved" : "rejected");
        String approvedToolResult = null;
        if (approved) {
            approvedToolResult = executeTool(
                    history,
                    pending.toolCallId(),
                    pending.toolName(),
                    pending.argumentsJson(),
                    context);
        } else {
            history.add(ChatMessage.tool(pending.toolCallId(), REJECTED_TOOL_RESULT));
        }
        return runSteps(history, context, approvedToolResult);
    }

    private String executeTool(
            List<ChatMessage> history,
            String toolCallId,
            String toolName,
            String argumentsJson,
            GuestContext context) {
        Map<String, Object> arguments = parseArguments(argumentsJson);
        if (arguments == null) {
            history.add(ChatMessage.tool(toolCallId, INVALID_ARGUMENTS_REPLY));
            return null;
        }

        ToolResult result = toolGateway.call(toolName, arguments, context);
        String toolText = result.error() ? "ERROR: " + result.text() : result.text();
        history.add(ChatMessage.tool(toolCallId, toolText));
        return result.text();
    }

    private AgentTurn runSteps(List<ChatMessage> history, GuestContext context, String approvedToolResult) {
        int stepsUsed = 0;
        try {
            for (; stepsUsed < agentProperties.maxSteps(); stepsUsed++) {
                LlmResponse response = chatModel.complete(history, toolGateway.tools());
                List<ToolCall> toolCalls = response.toolCalls();
                if (toolCalls == null || toolCalls.isEmpty()) {
                    if (response.content() == null || response.content().isBlank()) {
                        continue;
                    }
                    history.add(ChatMessage.assistant(response.content(), List.of()));
                    return new AgentTurn(response.content(), null, false, stepsUsed + 1);
                }

                history.add(ChatMessage.assistant(response.content(), toolCalls));
                for (int index = 0; index < toolCalls.size(); index++) {
                    ToolCall toolCall = toolCalls.get(index);
                    if (agentProperties.requiresApproval(toolCall.name())) {
                        return pauseForApproval(history, toolCalls, index, stepsUsed);
                    }

                    executeTool(
                            history,
                            toolCall.id(),
                            toolCall.name(),
                            toolCall.argumentsJson(),
                            context);
                }
            }
        } catch (LlmException exception) {
            LOGGER.warn("LLM call failed at step {}: {}", stepsUsed + 1, exception.getMessage());
            String reply = approvedToolResult != null
                    ? approvedToolResult + APPROVED_TOOL_FALLBACK_SUFFIX
                    : exception.status() == 429 ? LLM_RATE_LIMIT_REPLY : LLM_ERROR_REPLY;
            return new AgentTurn(reply, null, false, stepsUsed + 1);
        }

        int maxSteps = agentProperties.maxSteps();
        return new AgentTurn(
                "I stopped after " + maxSteps + " "
                        + (maxSteps == 1 ? "step" : "steps")
                        + " without finishing this request. Please try again or rephrase it.",
                null,
                true,
                maxSteps);
    }

    private AgentTurn pauseForApproval(
            List<ChatMessage> history,
            List<ToolCall> toolCalls,
            int index,
            int stepsUsed) {
        for (int unhandledIndex = index + 1; unhandledIndex < toolCalls.size(); unhandledIndex++) {
            ToolCall unhandledToolCall = toolCalls.get(unhandledIndex);
            history.add(ChatMessage.tool(
                    unhandledToolCall.id(),
                    "Not run: another action is waiting for the guest's approval."));
        }

        ToolCall toolCall = toolCalls.get(index);
        return new AgentTurn(
                null,
                new PendingApproval(
                        toolCall.id(),
                        toolCall.name(),
                        toolCall.argumentsJson(),
                        UUID.randomUUID().toString(),
                        ApprovalSummary.describe(toolCall.name(), toolCall.argumentsJson(), objectMapper)),
                false,
                stepsUsed + 1);
    }

    private Map<String, Object> parseArguments(String argumentsJson) {
        try {
            Object parsed = objectMapper.readValue(argumentsJson, Object.class);
            if (!(parsed instanceof Map<?, ?> parsedMap)) {
                return null;
            }
            Map<String, Object> arguments = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : parsedMap.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    return null;
                }
                arguments.put(key, entry.getValue());
            }
            return arguments;
        } catch (RuntimeException exception) {
            return null;
        }
    }
}

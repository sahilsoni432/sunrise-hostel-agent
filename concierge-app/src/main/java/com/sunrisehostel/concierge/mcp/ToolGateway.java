package com.sunrisehostel.concierge.mcp;

import java.util.List;
import java.util.Map;

import com.sunrisehostel.concierge.agent.GuestContext;
import com.sunrisehostel.concierge.llm.ToolDefinition;

public interface ToolGateway {

    List<ToolDefinition> tools();

    ToolResult call(String toolName, Map<String, Object> arguments, GuestContext context);
}

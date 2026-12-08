package com.sunrisehostel.concierge.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;

import com.sunrisehostel.concierge.agent.GuestContext;
import com.sunrisehostel.concierge.config.McpServerProperties;
import com.sunrisehostel.concierge.llm.ToolDefinition;
import org.junit.jupiter.api.Test;

class McpToolGatewayIT {

    private static final Set<String> IDENTITY_PROPERTIES =
            Set.of("guest_id", "guest", "room", "booking_id");

    @Test
    void startsRealMcpServerListsToolsAndPassesGuestContextOutOfArguments() {
        McpServerProperties properties = new McpServerProperties(
                "../hostel-mcp-server/target/hostel-mcp-server.jar",
                "../data/guests.json",
                "2026-12-03");
        try (McpToolGateway gateway = new McpToolGateway(properties)) {
            var tools = gateway.tools();
            assertThat(tools).isSameAs(gateway.tools()).hasSize(3);
            assertThat(tools).extracting(ToolDefinition::name).containsExactlyInAnyOrder(
                    "booking_get_mine",
                    "booking_request_checkin",
                    "booking_request_checkout");
            for (ToolDefinition tool : tools) {
                Map<String, Object> schema = tool.parametersSchema();
                Object schemaProperties = schema.get("properties");
                assertThat(schemaProperties).isInstanceOf(Map.class);
                if (schemaProperties instanceof Map<?, ?> propertyMap) {
                    assertThat(propertyMap.keySet())
                            .noneMatch(property -> IDENTITY_PROPERTIES.contains(property));
                }
            }

            ToolResult matchingRoom = gateway.call(
                    "booking_get_mine", Map.of(), new GuestContext("G1", 305));
            ToolResult mismatchedRoom = gateway.call(
                    "booking_get_mine", Map.of(), new GuestContext("G1", 204));

            assertThat(matchingRoom.error()).isFalse();
            assertThat(matchingRoom.text()).contains("305");
            LocalDate expectedCheckout = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(4);
            assertThat(matchingRoom.text()).contains("checkout " + expectedCheckout);
            assertThat(mismatchedRoom.error()).isTrue();
        }
    }
}

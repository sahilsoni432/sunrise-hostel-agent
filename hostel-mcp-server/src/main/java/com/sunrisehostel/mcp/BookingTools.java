package com.sunrisehostel.mcp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class BookingTools {

    private static final String NO_GUEST_SESSION = "No guest session. Please log in again.";
    private static final String INVALID_REQUESTED_TIME = "Please provide a requested time in ISO local date-time format, for example 2026-12-08T14:00:00.";
    private static final String IDENTITY_ARGUMENT_MESSAGE =
            "For privacy, I can only access the booking of the logged-in guest.";
    private static final String SESSION_MISMATCH_MESSAGE =
            "Session does not match this booking. Please log in again.";
    private static final Set<String> IDENTITY_ARGUMENT_KEYS =
            Set.of("guest_id", "guest", "room", "room_number", "booking_id");
    private static final Logger LOGGER = LoggerFactory.getLogger(BookingTools.class);

    private final BookingStore bookingStore;

    public BookingTools(BookingStore bookingStore) {
        this.bookingStore = bookingStore;
    }

    public static McpSchema.Tool bookingGetMineTool() {
        return McpSchema.Tool.builder(
                        "booking_get_mine",
                        Map.of("type", "object", "properties", Map.of(), "additionalProperties", false))
                .description("Look up the logged-in guest's booking. Takes no parameters. Use this to show the guest's room, stay dates, and current booking status.")
                .build();
    }

    public static McpSchema.Tool bookingRequestCheckinTool() {
        return requestedTimeTool(
                "booking_request_checkin",
                "Request check-in for the logged-in guest. Use when the guest asks to check in. requested_time must be an ISO local date-time such as 2026-12-08T14:00:00. Returns the updated booking status or a guest-friendly reason the request cannot be made.");
    }

    public static McpSchema.Tool bookingRequestCheckoutTool() {
        return requestedTimeTool(
                "booking_request_checkout",
                "Request checkout for the logged-in guest. Use when the guest asks to check out. requested_time must be an ISO local date-time such as 2026-12-09T10:00:00. Returns the updated booking status or a guest-friendly reason the request cannot be made.");
    }

    public CallToolResult bookingGetMine(McpSyncServerExchange exchange, CallToolRequest request) {
        return execute("booking_get_mine", request, () -> bookingGetMineResult(request));
    }

    private CallToolResult bookingGetMineResult(CallToolRequest request) {
        GuestResolution resolution = resolveGuest(request);
        if (!resolution.success()) {
            return error(resolution.errorMessage());
        }
        Guest guest = resolution.guest();

        StringBuilder bookingDetails = new StringBuilder("Booking for ")
                .append(guest.name())
                .append(" (room ")
                .append(guest.room())
                .append("): check-in ")
                .append(guest.checkIn())
                .append(", checkout ")
                .append(guest.checkOut())
                .append(", status ")
                .append(guest.status().value());
        if (guest.checkedInAt() != null) {
            bookingDetails.append(", checked in at ").append(guest.checkedInAt());
        }
        if (guest.checkedOutAt() != null) {
            bookingDetails.append(", checked out at ").append(guest.checkedOutAt());
        }
        return success(bookingDetails.append('.').toString());
    }

    public CallToolResult bookingRequestCheckin(McpSyncServerExchange exchange, CallToolRequest request) {
        return execute("booking_request_checkin", request, () -> performUpdate(request, true));
    }

    public CallToolResult bookingRequestCheckout(McpSyncServerExchange exchange, CallToolRequest request) {
        return execute("booking_request_checkout", request, () -> performUpdate(request, false));
    }

    private CallToolResult performUpdate(CallToolRequest request, boolean checkIn) {
        GuestResolution resolution = resolveGuest(request);
        if (!resolution.success()) {
            return error(resolution.errorMessage());
        }
        String guestId = resolution.guestId();

        Object requestedTimeValue = request.arguments() == null ? null : request.arguments().get("requested_time");
        if (!(requestedTimeValue instanceof String requestedTimeText)) {
            return error(INVALID_REQUESTED_TIME);
        }

        LocalDateTime requestedTime;
        try {
            requestedTime = LocalDateTime.parse(requestedTimeText, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        } catch (DateTimeParseException exception) {
            return error(INVALID_REQUESTED_TIME);
        }

        BookingStore.UpdateResult result = checkIn
                ? bookingStore.requestCheckIn(guestId, requestedTime, requestedTimeText)
                : bookingStore.requestCheckOut(guestId, requestedTime, requestedTimeText);
        return result.success() ? success(result.message()) : error(result.message());
    }

    private GuestResolution resolveGuest(CallToolRequest request) {
        String guestId = guestIdFrom(request);
        if (guestId == null) {
            return new GuestResolution(null, null, NO_GUEST_SESSION);
        }
        Guest guest = bookingStore.findById(guestId).orElse(null);
        if (guest == null) {
            return new GuestResolution(null, null, "Booking not found.");
        }
        if (!roomMatches(request, guest)) {
            return new GuestResolution(null, null, SESSION_MISMATCH_MESSAGE);
        }
        return new GuestResolution(guestId, guest, null);
    }

    private CallToolResult execute(
            String toolName, CallToolRequest request, Supplier<CallToolResult> operation) {
        String guestId = guestIdFrom(request);
        CallToolResult result = hasIdentityArgument(request)
                ? error(IDENTITY_ARGUMENT_MESSAGE)
                : operation.get();
        String loggedGuestId = guestId == null ? "missing" : guestId.replace('\n', '_').replace('\r', '_');
        LOGGER.info("tool={} guest_id={} outcome={}",
                toolName, loggedGuestId, Boolean.TRUE.equals(result.isError()) ? "error" : "success");
        return result;
    }

    private static boolean hasIdentityArgument(CallToolRequest request) {
        return request.arguments() != null
                && IDENTITY_ARGUMENT_KEYS.stream().anyMatch(request.arguments()::containsKey);
    }

    private static boolean roomMatches(CallToolRequest request, Guest guest) {
        if (request.meta() == null || !(request.meta().get("room") instanceof Number roomValue)) {
            return false;
        }
        try {
            return new BigDecimal(roomValue.toString()).compareTo(BigDecimal.valueOf(guest.room())) == 0;
        } catch (NumberFormatException exception) {
            return false;
        }
    }

    private static String guestIdFrom(CallToolRequest request) {
        if (request.meta() == null) {
            return null;
        }
        Object guestId = request.meta().get("guest_id");
        return guestId instanceof String id && !id.isBlank() ? id : null;
    }

    private static McpSchema.Tool requestedTimeTool(String name, String description) {
        Map<String, Object> inputSchema = Map.of(
                "type", "object",
                "properties", Map.of(
                        "requested_time", Map.of(
                                "type", "string",
                                "description", "Requested time as an ISO local date-time, for example 2026-12-08T14:00:00.")),
                "required", List.of("requested_time"),
                "additionalProperties", false);
        return McpSchema.Tool.builder(name, inputSchema).description(description).build();
    }

    private static CallToolResult success(String message) {
        return CallToolResult.builder().textContent(List.of(message)).isError(false).build();
    }

    private static CallToolResult error(String message) {
        return CallToolResult.builder().textContent(List.of(message)).isError(true).build();
    }

    private record GuestResolution(String guestId, Guest guest, String errorMessage) {

        private boolean success() {
            return errorMessage == null;
        }
    }
}

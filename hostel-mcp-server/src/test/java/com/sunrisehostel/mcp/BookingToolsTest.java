package com.sunrisehostel.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;

class BookingToolsTest {

    private static final ZoneId HOSTEL_ZONE = ZoneId.of("Asia/Kolkata");
    private static final String GUESTS_JSON = """
            [
              {"id":"G3","name":"Rohan Verma","room":112,"check_in":"2026-12-08","checkout":"2026-12-10","status":"booked"},
              {"id":"G4","name":"Sara Khan","room":410,"check_in":"2026-11-25","checkout":"2026-11-28","status":"checked-out"}
            ]
            """;

    @TempDir
    Path tempDir;

    private Path dataFile;

    @BeforeEach
    void setUp() throws IOException {
        dataFile = tempDir.resolve("guests.json");
        Files.writeString(dataFile, GUESTS_JSON);
    }

    @Test
    void allowsCheckInThenCheckoutAndKeepsTheTransitionsInMemory() throws IOException {
        BookingStore store = storeAt("2026-12-02T10:00:00Z");
        BookingTools tools = new BookingTools(store);

        CallToolResult checkIn = tools.bookingRequestCheckin(null, request(
                "booking_request_checkin", Map.of("requested_time", "2026-12-08T14:00:00"), "G3"));

        assertThat(checkIn.isError()).isFalse();
        assertThat(checkIn.content()).extracting(content -> ((TextContent) content).text())
                .containsExactly("Checked in. Check-in time: 8 Dec 2026 at 2:00 PM. "
                        + "Booking status is now checked-in.");
        CallToolResult bookingAfterCheckIn = tools.bookingGetMine(
                null, request("booking_get_mine", Map.of(), "G3"));
        assertThat(bookingAfterCheckIn.content()).extracting(content -> ((TextContent) content).text())
                .containsExactly("Booking for Rohan Verma (room 112): check-in 2026-12-08, checkout 2026-12-10, status checked-in, checked in at 2026-12-08T14:00:00.");
        CallToolResult checkOut = tools.bookingRequestCheckout(null, request(
                "booking_request_checkout", Map.of("requested_time", "2026-12-09T10:00:00"), "G3"));

        assertThat(checkOut.isError()).isFalse();
        assertThat(checkOut.content()).extracting(content -> ((TextContent) content).text())
                .containsExactly("Checked out. New checkout time: 9 Dec 2026 at 10:00 AM. "
                        + "Booking status is now checked-out.");
        assertThat(store.findById("G3")).get().satisfies(guest -> {
            assertThat(guest.status()).isEqualTo(BookingStatus.CHECKED_OUT);
            assertThat(guest.checkedInAt()).isEqualTo("2026-12-08T14:00:00");
            assertThat(guest.checkedOutAt()).isEqualTo("2026-12-09T10:00:00");
            assertThat(guest.checkOut()).isEqualTo("2026-12-09");
        });

        CallToolResult booking = tools.bookingGetMine(null, request("booking_get_mine", Map.of(), "G3"));
        assertThat(booking.content()).extracting(content -> ((TextContent) content).text())
                .containsExactly("Booking for Rohan Verma (room 112): check-in 2026-12-08, checkout 2026-12-09, status checked-out, checked in at 2026-12-08T14:00:00, checked out at 2026-12-09T10:00:00.");
    }

    @Test
    void rejectsCheckoutBeforeCheckIn() throws IOException {
        BookingTools tools = new BookingTools(storeAt("2026-12-02T10:00:00Z"));

        CallToolResult result = tools.bookingRequestCheckout(null, request(
                "booking_request_checkout", Map.of("requested_time", "2026-12-09T10:00:00"), "G3"));

        assertToolError(result, "You haven't checked in yet, so checkout isn't possible.");
    }

    @Test
    void rejectsRequestedTimeInThePast() throws IOException {
        BookingTools tools = new BookingTools(storeAt("2026-12-09T10:00:00Z"));

        CallToolResult result = tools.bookingRequestCheckin(null, request(
                "booking_request_checkin", Map.of("requested_time", "2026-12-09T15:00:00"), "G3"));

        assertToolError(result, "The requested time can't be in the past.");
    }

    @Test
    void rejectsRequestedTimeOutsideTheStay() throws IOException {
        BookingTools tools = new BookingTools(storeAt("2026-12-02T10:00:00Z"));

        CallToolResult result = tools.bookingRequestCheckin(null, request(
                "booking_request_checkin", Map.of("requested_time", "2026-12-11T10:00:00"), "G3"));

        assertToolError(result, "The requested time must fall between your check-in and checkout dates, inclusive.");
    }

    @Test
    void rejectsNonLocalDateTimeInput() throws IOException {
        BookingTools tools = new BookingTools(storeAt("2026-12-02T10:00:00Z"));

        CallToolResult result = tools.bookingRequestCheckin(null, request(
                "booking_request_checkin", Map.of("requested_time", "2026-12-09T15:00:00+05:30"), "G3"));

        assertToolError(result,
                "Please provide a requested time in ISO local date-time format, for example 2026-12-08T14:00:00.");
    }

    @Test
    void rejectsMissingGuestMetadata() throws IOException {
        BookingTools tools = new BookingTools(storeAt("2026-12-02T10:00:00Z"));

        CallToolResult result = tools.bookingGetMine(null, new CallToolRequest("booking_get_mine", Map.of(), null));

        assertToolError(result, "No guest session. Please log in again.");
    }

    @Test
    void rejectsUnknownGuestFromMetadata() throws IOException {
        BookingTools tools = new BookingTools(storeAt("2026-12-02T10:00:00Z"));

        CallToolResult result = tools.bookingGetMine(null, request("booking_get_mine", Map.of(), "unknown"));

        assertToolError(result, "Booking not found.");
    }

    @Test
    void rejectsIdentityArgumentsBeforeAccessingTheStore() throws IOException {
        BookingTools tools = new BookingTools(storeThatMustNotBeAccessed());
        Map<String, Object> meta = Map.of("guest_id", "G3", "room", 112);
        List<String> identityKeys = List.of("guest_id", "guest", "room", "room_number", "booking_id");

        for (String identityKey : identityKeys) {
            CallToolRequest lookupRequest = new CallToolRequest(
                    "booking_get_mine", Map.of(identityKey, "untrusted"), meta);
            CallToolRequest checkInRequest = new CallToolRequest(
                    "booking_request_checkin",
                    Map.of(identityKey, "untrusted", "requested_time", "2026-12-08T14:00:00"),
                    meta);
            CallToolRequest checkOutRequest = new CallToolRequest(
                    "booking_request_checkout",
                    Map.of(identityKey, "untrusted", "requested_time", "2026-12-09T10:00:00"),
                    meta);

            assertToolError(tools.bookingGetMine(null, lookupRequest),
                    "For privacy, I can only access the booking of the logged-in guest.");
            assertToolError(tools.bookingRequestCheckin(null, checkInRequest),
                    "For privacy, I can only access the booking of the logged-in guest.");
            assertToolError(tools.bookingRequestCheckout(null, checkOutRequest),
                    "For privacy, I can only access the booking of the logged-in guest.");
        }
    }

    @Test
    void rejectsRoomMismatchWithoutChangingTheBooking() throws IOException {
        BookingStore store = storeAt("2026-12-02T10:00:00Z");
        BookingTools tools = new BookingTools(store);
        CallToolRequest request = new CallToolRequest(
                "booking_request_checkin",
                Map.of("requested_time", "2026-12-08T14:00:00"),
                Map.of("guest_id", "G3", "room", 410));

        CallToolResult result = tools.bookingRequestCheckin(null, request);

        assertToolError(result, "Session does not match this booking. Please log in again.");
        assertThat(store.findById("G3")).get().extracting(Guest::status).isEqualTo(BookingStatus.BOOKED);
    }

    @Test
    void rejectsRoomMismatchWhenLookingUpTheBooking() throws IOException {
        BookingTools tools = new BookingTools(storeAt("2026-12-02T10:00:00Z"));

        CallToolResult result = tools.bookingGetMine(null, request("booking_get_mine", Map.of(), "G3", 410));

        assertToolError(result, "Session does not match this booking. Please log in again.");
    }

    @Test
    void rejectsCheckoutForAlreadyCheckedOutGuest() throws IOException {
        BookingTools tools = new BookingTools(storeAt("2026-12-02T10:00:00Z"));

        CallToolResult result = tools.bookingRequestCheckout(null, request(
                "booking_request_checkout", Map.of("requested_time", "2026-11-28T07:00:00"), "G4", 410));

        assertToolError(result, "You've already checked out.");
    }

    private BookingStore storeAt(String instant) throws IOException {
        Clock clock = Clock.fixed(Instant.parse(instant), HOSTEL_ZONE);
        return new BookingStore(dataFile, clock);
    }

    private BookingStore storeThatMustNotBeAccessed() throws IOException {
        return new BookingStore(dataFile, Clock.fixed(Instant.parse("2026-12-02T10:00:00Z"), HOSTEL_ZONE)) {
            @Override
            public synchronized Optional<Guest> findById(String guestId) {
                throw new AssertionError("Identity arguments must be rejected before store access.");
            }

            @Override
            public synchronized UpdateResult requestCheckIn(
                    String guestId, LocalDateTime requestedTime, String requestedTimeValue) {
                throw new AssertionError("Identity arguments must be rejected before store access.");
            }

            @Override
            public synchronized UpdateResult requestCheckOut(
                    String guestId, LocalDateTime requestedTime, String requestedTimeValue) {
                throw new AssertionError("Identity arguments must be rejected before store access.");
            }
        };
    }

    private static CallToolRequest request(String name, Map<String, Object> arguments, String guestId) {
        return request(name, arguments, guestId, 112);
    }

    private static CallToolRequest request(
            String name, Map<String, Object> arguments, String guestId, int room) {
        return new CallToolRequest(name, arguments, Map.of("guest_id", guestId, "room", room));
    }

    private static void assertToolError(CallToolResult result, String expectedMessage) {
        assertThat(result.isError()).isTrue();
        assertThat(result.content()).extracting(content -> ((TextContent) content).text())
                .containsExactly(expectedMessage);
    }
}

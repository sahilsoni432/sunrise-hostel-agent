package com.sunrisehostel.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BookingStoreTest {

    private static final String GUESTS_JSON = """
            [
              {"id":"G1","name":"Aarav Sharma","room":305,"check_in":"2026-12-01","checkout":"2026-12-07","status":"checked-in","checked_in_at":"2026-12-01T14:30:45"},
              {"id":"G3","name":"Rohan Verma","room":112,"check_in":"2026-12-08","checkout":"2026-12-10","status":"booked"}
            ]
            """;
    private static final ZoneId HOSTEL_ZONE = ZoneId.of("Asia/Kolkata");

    @TempDir
    Path tempDir;

    @Test
    void shiftsAllGuestDatesFromReferenceDateToToday() throws IOException {
        BookingStore store = new BookingStore(
                writeGuests(GUESTS_JSON),
                Clock.fixed(Instant.parse("2026-12-08T04:30:00Z"), HOSTEL_ZONE),
                LocalDate.of(2026, 12, 3));

        assertThat(store.findById("G1")).get().satisfies(guest -> {
            assertThat(guest.checkIn()).isEqualTo("2026-12-06");
            assertThat(guest.checkOut()).isEqualTo("2026-12-12");
            assertThat(guest.checkedInAt()).isEqualTo("2026-12-06T14:30:45");
        });
        assertThat(store.findById("G3")).get().satisfies(guest -> {
            assertThat(guest.checkIn()).isEqualTo("2026-12-13");
            assertThat(guest.checkOut()).isEqualTo("2026-12-15");
        });
    }

    @Test
    void leavesGuestDatesUnchangedWhenReferenceDateIsNull() throws IOException {
        BookingStore store = new BookingStore(
                writeGuests(GUESTS_JSON),
                Clock.fixed(Instant.parse("2026-12-08T04:30:00Z"), HOSTEL_ZONE),
                null);

        assertThat(store.findById("G1")).get().satisfies(guest -> {
            assertThat(guest.checkIn()).isEqualTo("2026-12-01");
            assertThat(guest.checkOut()).isEqualTo("2026-12-07");
            assertThat(guest.checkedInAt()).isEqualTo("2026-12-01T14:30:45");
        });
        assertThat(store.findById("G3")).get().satisfies(guest -> {
            assertThat(guest.checkIn()).isEqualTo("2026-12-08");
            assertThat(guest.checkOut()).isEqualTo("2026-12-10");
        });
    }

    @Test
    void rejectsDuplicateGuestIds() throws IOException {
        Path dataFile = writeGuests("""
                [
                  {"id":"G1","name":"Aarav","room":305,"check_in":"2026-12-01","checkout":"2026-12-07","status":"booked"},
                  {"id":"G1","name":"Meera","room":204,"check_in":"2026-11-30","checkout":"2026-12-05","status":"booked"}
                ]
                """);

        assertThatThrownBy(() -> new BookingStore(dataFile, Clock.systemUTC()))
                .hasMessageContaining("Duplicate guest id in data file: G1");
    }

    @Test
    void rejectsUnknownBookingStatus() throws IOException {
        Path dataFile = writeGuests("""
                [{"id":"G1","name":"Aarav","room":305,"check_in":"2026-12-01","checkout":"2026-12-07","status":"pending"}]
                """);

        assertThatThrownBy(() -> new BookingStore(dataFile, Clock.systemUTC()))
                .hasStackTraceContaining("Unknown booking status: pending");
    }

    @Test
    void rejectsCheckoutBeforeCheckIn() throws IOException {
        Path dataFile = writeGuests("""
                [{"id":"G1","name":"Aarav","room":305,"check_in":"2026-12-07","checkout":"2026-12-01","status":"booked"}]
                """);

        assertThatThrownBy(() -> new BookingStore(dataFile, Clock.systemUTC()))
                .hasMessageContaining("Guest data has checkout before check-in: G1");
    }

    @Test
    void wrapsInvalidDateWithGuestId() throws IOException {
        Path dataFile = writeGuests("""
                [{"id":"G1","name":"Aarav","room":305,"check_in":"not-a-date","checkout":"2026-12-07","status":"booked"}]
                """);

        assertThatThrownBy(() -> new BookingStore(dataFile, Clock.systemUTC()))
                .hasMessageContaining("Guest data has an invalid date: G1");
    }

    private Path writeGuests(String guests) throws IOException {
        Path dataFile = tempDir.resolve("guests.json");
        Files.writeString(dataFile, guests);
        return dataFile;
    }
}

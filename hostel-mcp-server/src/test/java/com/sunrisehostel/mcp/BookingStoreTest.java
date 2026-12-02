package com.sunrisehostel.mcp;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BookingStoreTest {

    @TempDir
    Path tempDir;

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

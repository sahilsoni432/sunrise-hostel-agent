package com.sunrisehostel.mcp;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;

public class HostelMcpServer {

    private static final ZoneId HOSTEL_ZONE = ZoneId.of("Asia/Kolkata");

    private HostelMcpServer() {
    }

    public static void main(String[] args) throws Exception {
        Clock clock = Clock.system(HOSTEL_ZONE);
        String configuredReferenceDate = System.getenv("HOSTEL_DATA_REFERENCE_DATE");
        LocalDate referenceDate = null;
        if (configuredReferenceDate != null && !configuredReferenceDate.isBlank()) {
            try {
                referenceDate = LocalDate.parse(configuredReferenceDate);
            } catch (DateTimeParseException exception) {
                System.err.println("Invalid HOSTEL_DATA_REFERENCE_DATE: " + configuredReferenceDate);
                System.exit(1);
                return;
            }
            LocalDate today = LocalDate.now(clock);
            long daysToShift = ChronoUnit.DAYS.between(referenceDate, today);
            System.err.println("Mock dates shifted by " + daysToShift + " days (reference "
                    + referenceDate + ", today " + today + ")");
        }

        String configuredDataFile = System.getenv("HOSTEL_DATA_FILE");
        Path dataFile = configuredDataFile == null || configuredDataFile.isBlank()
                ? Path.of("data", "guests.json")
                : Path.of(configuredDataFile);

        BookingStore bookingStore;
        try {
            bookingStore = new BookingStore(dataFile, clock, referenceDate);
        } catch (IOException | RuntimeException exception) {
            String message = exception.getMessage();
            if (message == null) {
                message = exception.getClass().getSimpleName();
            }
            System.err.println("Could not load guest data from " + dataFile.toAbsolutePath().normalize()
                    + ": " + message.replaceAll("[\\r\\n]+", " ").trim());
            System.exit(1);
            return;
        }
        BookingTools bookingTools = new BookingTools(bookingStore);
        StdioServerTransportProvider transport = new StdioServerTransportProvider(McpJsonDefaults.getMapper());

        McpServer.sync(transport)
                .serverInfo("sunrise-hostel-bookings", "1.0.0")
                .toolCall(BookingTools.bookingGetMineTool(), bookingTools::bookingGetMine)
                .toolCall(BookingTools.bookingRequestCheckinTool(), bookingTools::bookingRequestCheckin)
                .toolCall(BookingTools.bookingRequestCheckoutTool(), bookingTools::bookingRequestCheckout)
                .validateToolInputs(false)
                .build();
    }
}

package com.sunrisehostel.mcp;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneId;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;

public class HostelMcpServer {

    private static final ZoneId HOSTEL_ZONE = ZoneId.of("Asia/Kolkata");

    private HostelMcpServer() {
    }

    public static void main(String[] args) throws Exception {
        String configuredDataFile = System.getenv("HOSTEL_DATA_FILE");
        Path dataFile = configuredDataFile == null || configuredDataFile.isBlank()
                ? Path.of("data", "guests.json")
                : Path.of(configuredDataFile);

        BookingStore bookingStore;
        try {
            bookingStore = new BookingStore(dataFile, Clock.system(HOSTEL_ZONE));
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

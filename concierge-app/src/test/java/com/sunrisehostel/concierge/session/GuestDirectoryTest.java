package com.sunrisehostel.concierge.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.sunrisehostel.concierge.agent.GuestContext;
import com.sunrisehostel.concierge.config.McpServerProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class GuestDirectoryTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void sortsGuestsAndLooksUpKnownAndUnknownContexts() throws IOException {
        Path guestFile = Files.writeString(
                temporaryDirectory.resolve("guests.json"),
                """
                [
                  {"id":"G2","name":"Second Guest","room":204,"status":"booked"},
                  {"id":"G1","name":"First Guest","room":305,"status":"checked-in"}
                ]
                """);

        GuestDirectory directory = new GuestDirectory(
                new McpServerProperties(null, guestFile.toString(), null),
                JsonMapper.builder().build());

        assertThat(directory.guests())
                .extracting(GuestSummary::id)
                .containsExactly("G1", "G2");
        assertThat(directory.contextFor("G1")).contains(new GuestContext("G1", 305));
        assertThat(directory.contextFor("missing")).isEmpty();
        assertThat(directory.find("G1")).contains(directory.guests().get(0));
        assertThat(directory.find("missing")).isEmpty();
        assertThat(directory.guests()).isUnmodifiable();
    }
}

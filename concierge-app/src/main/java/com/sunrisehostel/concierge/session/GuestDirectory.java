package com.sunrisehostel.concierge.session;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.sunrisehostel.concierge.agent.GuestContext;
import com.sunrisehostel.concierge.config.McpServerProperties;
import com.sunrisehostel.concierge.config.PathResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

@Component
public class GuestDirectory {

    private final List<GuestSummary> guests;

    public GuestDirectory(McpServerProperties properties, ObjectMapper objectMapper) {
        Path dataFile = PathResolver.resolveFromWorkingDirectory(properties.dataFile());
        try {
            String json = Files.readString(dataFile);
            GuestSummary[] parsedGuests = (GuestSummary[]) objectMapper.readerFor(GuestSummary[].class)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(json);
            this.guests = Arrays.stream(parsedGuests)
                    .sorted(Comparator.comparing(GuestSummary::id))
                    .toList();
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read guest directory at " + dataFile, exception);
        }
    }

    public List<GuestSummary> guests() {
        return guests;
    }

    public Optional<GuestSummary> find(String guestId) {
        return guests.stream()
                .filter(guest -> guest.id().equals(guestId))
                .findFirst();
    }

    public Optional<GuestContext> contextFor(String guestId) {
        return find(guestId)
                .map(guest -> new GuestContext(guest.id(), guest.room()));
    }
}

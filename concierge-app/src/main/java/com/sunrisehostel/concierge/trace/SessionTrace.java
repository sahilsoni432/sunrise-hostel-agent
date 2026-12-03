package com.sunrisehostel.concierge.trace;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.sunrisehostel.concierge.config.AgentProperties;
import com.sunrisehostel.concierge.config.PathResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

public class SessionTrace implements TraceRecorder {

    private static final Logger LOGGER = LoggerFactory.getLogger(SessionTrace.class);
    private static final int MAX_EVENTS = 200;
    private static final DateTimeFormatter FILE_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final Clock clock;
    private final JsonMapper jsonMapper;
    private final Path file;
    private final String fileName;
    private final List<TraceEvent> events = new ArrayList<>();
    private int turn;
    private long eventCount;
    private boolean writeFailed;

    public SessionTrace(
            String guestId,
            Clock clock,
            JsonMapper jsonMapper,
            AgentProperties.Trace properties) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper");
        Objects.requireNonNull(properties, "properties");

        if (!properties.enabled()) {
            file = null;
            fileName = null;
            return;
        }

        Path traceFile = null;
        String traceFileName = null;
        try {
            Path directory = PathResolver.resolveOutputDirectory(
                    properties.dir(),
                    Path.of("").toAbsolutePath().normalize());
            Files.createDirectories(directory);
            String timestamp = FILE_TIMESTAMP.withZone(clock.getZone()).format(clock.instant());
            traceFileName = timestamp + "-" + guestId + "-"
                    + UUID.randomUUID().toString().substring(0, 8) + ".jsonl";
            traceFile = directory.resolve(traceFileName);
            Files.createFile(traceFile);
        } catch (IOException | RuntimeException exception) {
            warnWriteFailure(exception);
            writeFailed = true;
            traceFile = null;
            traceFileName = null;
        }
        file = traceFile;
        fileName = traceFileName;
    }

    @Override
    public synchronized void record(String type, Map<String, Object> data) {
        if ("user_message".equals(type) || "approval_decision".equals(type)) {
            turn++;
        }
        TraceEvent event = new TraceEvent(
                OffsetDateTime.ofInstant(clock.instant(), clock.getZone()).toString(),
                turn,
                type,
                data);
        events.add(event);
        if (events.size() > MAX_EVENTS) {
            events.remove(0);
        }
        eventCount++;
        write(event);
    }

    public synchronized List<TraceEvent> events() {
        return List.copyOf(events);
    }

    public synchronized long eventCursor() {
        return eventCount;
    }

    public synchronized List<TraceEvent> eventsSince(long cursor) {
        long firstRetainedEvent = eventCount - events.size();
        int startIndex = (int) Math.max(0, Math.min(events.size(), cursor - firstRetainedEvent));
        return List.copyOf(events.subList(startIndex, events.size()));
    }

    public String fileName() {
        return fileName;
    }

    private void write(TraceEvent event) {
        if (file == null || writeFailed) {
            return;
        }

        String jsonLine;
        try {
            jsonLine = jsonMapper.writeValueAsString(event);
        } catch (RuntimeException exception) {
            writeFailed = true;
            warnWriteFailure(exception);
            return;
        }

        try (BufferedWriter writer = Files.newBufferedWriter(
                file,
                StandardCharsets.UTF_8,
                StandardOpenOption.WRITE,
                StandardOpenOption.APPEND)) {
            writer.write(jsonLine);
            writer.newLine();
            writer.flush();
        } catch (IOException | RuntimeException exception) {
            writeFailed = true;
            warnWriteFailure(exception);
        }
    }

    private static void warnWriteFailure(Exception exception) {
        LOGGER.warn("Could not write session trace; continuing without file output", exception);
    }
}

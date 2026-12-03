package com.sunrisehostel.concierge.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.sunrisehostel.concierge.config.AgentProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class SessionTraceTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void writesJsonLinesThatCanBeReadBack() throws IOException {
        JsonMapper jsonMapper = JsonMapper.builder().build();
        Path traceDirectory = temporaryDirectory.resolve("new-traces");
        SessionTrace trace = new SessionTrace(
                "G1",
                fixedClock(),
                jsonMapper,
                new AgentProperties.Trace(true, traceDirectory.toString()));
        Map<String, Object> modelData = new LinkedHashMap<>();
        modelData.put("reply", null);
        modelData.put("toolCalls", List.of());

        trace.record("user_message", Map.of("text", "Hello"));
        trace.record("model_call", modelData);

        assertThat(Files.isDirectory(traceDirectory)).isTrue();
        assertThat(trace.fileName()).matches("20261203-150405-G1-[0-9a-f]{8}\\.jsonl");
        List<String> lines = Files.readAllLines(traceDirectory.resolve(trace.fileName()));
        assertThat(lines).hasSize(2);
        TraceEvent first = jsonMapper.readValue(lines.get(0), TraceEvent.class);
        TraceEvent second = jsonMapper.readValue(lines.get(1), TraceEvent.class);
        assertThat(first.time()).isEqualTo("2026-12-03T15:04:05+05:30");
        assertThat(first.turn()).isEqualTo(1);
        assertThat(first.type()).isEqualTo("user_message");
        assertThat(first.data()).containsEntry("text", "Hello");
        assertThat(second.turn()).isEqualTo(1);
        assertThat(second.type()).isEqualTo("model_call");
        assertThat(second.data()).containsEntry("reply", null);
    }

    @Test
    void retainsOnlyTheLastTwoHundredEventsInMemory() {
        SessionTrace trace = new SessionTrace(
                "G1",
                fixedClock(),
                JsonMapper.builder().build(),
                new AgentProperties.Trace(false, temporaryDirectory.resolve("disabled").toString()));

        for (int step = 0; step < 205; step++) {
            trace.record("model_call", Map.of("step", step));
        }

        assertThat(trace.events()).hasSize(200);
        assertThat(trace.events().get(0).data()).containsEntry("step", 5);
        assertThat(trace.events().get(199).data()).containsEntry("step", 204);
    }

    @Test
    void disabledTracingKeepsEventsInMemoryWithoutCreatingFiles() {
        Path traceDirectory = temporaryDirectory.resolve("disabled");
        SessionTrace trace = new SessionTrace(
                "G1",
                fixedClock(),
                JsonMapper.builder().build(),
                new AgentProperties.Trace(false, traceDirectory.toString()));

        trace.record("user_message", Map.of("text", "Hello"));

        assertThat(trace.fileName()).isNull();
        assertThat(Files.exists(traceDirectory)).isFalse();
        assertThat(trace.events()).hasSize(1);
    }

    private static Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-12-03T09:34:05Z"), ZoneId.of("Asia/Kolkata"));
    }
}

package com.sunrisehostel.concierge.agent;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import org.springframework.stereotype.Component;

@Component
public class SystemPromptFactory {

    private static final String PROMPT_RESOURCE = "/prompts/system-prompt.md";
    private static final DateTimeFormatter TODAY_FORMAT =
            DateTimeFormatter.ofPattern("EEEE d MMMM yyyy (yyyy-MM-dd)", Locale.ENGLISH);
    private static final DateTimeFormatter NOW_FORMAT =
            DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);

    private final Clock clock;
    private final String template;

    public SystemPromptFactory(Clock clock) {
        this.clock = clock;
        this.template = loadTemplate();
    }

    public String build() {
        var now = clock.instant().atZone(clock.getZone());
        return template
                .replace("{{today}}", TODAY_FORMAT.format(now))
                .replace("{{now}}", NOW_FORMAT.format(now))
                .replace("{{zone}}", clock.getZone().getId());
    }

    private static String loadTemplate() {
        try (InputStream input = SystemPromptFactory.class.getResourceAsStream(PROMPT_RESOURCE)) {
            if (input == null) {
                throw new IllegalStateException("Missing system prompt resource: " + PROMPT_RESOURCE);
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to load system prompt resource: " + PROMPT_RESOURCE, exception);
        }
    }
}

package com.sunrisehostel.concierge.trace;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record TraceEvent(String time, int turn, String type, Map<String, Object> data) {

    public TraceEvent {
        data = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(data, "data")));
    }
}

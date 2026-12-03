package com.sunrisehostel.concierge.trace;

import java.util.Map;

@FunctionalInterface
public interface TraceRecorder {

    TraceRecorder NONE = (type, data) -> {
    };

    void record(String type, Map<String, Object> data);
}

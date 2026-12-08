package com.sunrisehostel.concierge.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("mcp.server")
public record McpServerProperties(String jarPath, String dataFile, String dataReferenceDate) {

    public McpServerProperties {
        if (jarPath == null || jarPath.isBlank()) {
            jarPath = "hostel-mcp-server/target/hostel-mcp-server.jar";
        }
        if (dataFile == null || dataFile.isBlank()) {
            dataFile = "data/guests.json";
        }
    }

}

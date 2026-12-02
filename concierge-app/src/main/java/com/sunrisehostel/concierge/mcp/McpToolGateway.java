package com.sunrisehostel.concierge.mcp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.sunrisehostel.concierge.agent.GuestContext;
import com.sunrisehostel.concierge.config.McpServerProperties;
import com.sunrisehostel.concierge.llm.ToolDefinition;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class McpToolGateway implements ToolGateway, AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(McpToolGateway.class);
    private static final String UNAVAILABLE_MESSAGE =
            "The booking service is unavailable right now. Please try again.";

    private final McpSyncClient client;
    private final List<ToolDefinition> tools;

    public McpToolGateway(McpServerProperties properties) {
        Path workingDirectory = Path.of("").toAbsolutePath().normalize();
        Path jarPath = resolvePath(properties.jarPath(), workingDirectory);
        Path dataPath = resolvePath(properties.dataFile(), workingDirectory);
        if (!Files.isRegularFile(jarPath)) {
            throw new IllegalStateException(
                    "MCP server jar not found at " + jarPath + ". Run mvn -q package first.");
        }

        String javaExecutable = Path.of(
                System.getProperty("java.home"),
                "bin",
                System.getProperty("os.name").toLowerCase().contains("win") ? "java.exe" : "java")
                .toString();
        ServerParameters serverParameters = ServerParameters.builder(javaExecutable)
                .args("-jar", jarPath.toString())
                .addEnvVar("HOSTEL_DATA_FILE", dataPath.toString())
                .build();
        StdioClientTransport transport = new StdioClientTransport(serverParameters, McpJsonDefaults.getMapper());
        transport.setStdErrorHandler(line -> LOGGER.info("MCP server: {}", line));
        McpSyncClient startedClient = McpClient.sync(transport).build();
        try {
            startedClient.initialize();
        } catch (RuntimeException exception) {
            closeGracefully(startedClient, exception);
            throw new IllegalStateException("Could not start the MCP booking server.", exception);
        }

        this.client = startedClient;
        try {
            this.tools = client.listTools().tools().stream()
                    .map(tool -> new ToolDefinition(tool.name(), tool.description(), tool.inputSchema()))
                    .toList();
        } catch (RuntimeException exception) {
            closeGracefully(client, exception);
            throw new IllegalStateException("Could not load MCP booking tools.", exception);
        }
    }

    @Override
    public List<ToolDefinition> tools() {
        return tools;
    }

    @Override
    public ToolResult call(String toolName, Map<String, Object> arguments, GuestContext context) {
        Objects.requireNonNull(context, "context");
        try {
            CallToolRequest request = new CallToolRequest(
                    toolName,
                    arguments,
                    Map.of("guest_id", context.guestId(), "room", context.room()));
            McpSchema.CallToolResult result = client.callTool(request);
            String text = result.content().stream()
                    .filter(TextContent.class::isInstance)
                    .map(TextContent.class::cast)
                    .map(TextContent::text)
                    .reduce((left, right) -> left + System.lineSeparator() + right)
                    .orElse("");
            return new ToolResult(text, Boolean.TRUE.equals(result.isError()));
        } catch (Exception exception) {
            LOGGER.warn("MCP tool call failed for tool {}", toolName, exception);
            return new ToolResult(UNAVAILABLE_MESSAGE, true);
        }
    }

    @PreDestroy
    @Override
    public void close() {
        client.closeGracefully();
    }

    static Path resolvePath(String configured, Path workingDirectory) {
        Path configuredPath = Path.of(Objects.requireNonNull(configured, "configured"));
        Path workingDirectoryPath = workingDirectory.resolve(configuredPath).normalize();
        if (configuredPath.isAbsolute() || Files.exists(workingDirectoryPath)) {
            return workingDirectoryPath;
        }

        Path parentDirectory = workingDirectory.getParent();
        return (parentDirectory == null ? workingDirectoryPath : parentDirectory.resolve(configuredPath)).normalize();
    }

    private static void closeGracefully(McpSyncClient client, RuntimeException originalException) {
        try {
            client.closeGracefully();
        } catch (RuntimeException closeException) {
            originalException.addSuppressed(closeException);
        }
    }
}

package com.sunrisehostel.concierge.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class McpToolGatewayPathTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void resolvesRelativePathAgainstWorkingDirectoryWhenItExists() throws IOException {
        Path workingDirectory = Files.createDirectory(temporaryDirectory.resolve("app"));
        Path expected = Files.createFile(workingDirectory.resolve("server.jar"));

        assertThat(McpToolGateway.resolvePath("server.jar", workingDirectory)).isEqualTo(expected);
    }

    @Test
    void resolvesRelativePathAgainstWorkingDirectoryParentWhenNeeded() throws IOException {
        Path workingDirectory = Files.createDirectory(temporaryDirectory.resolve("app"));
        Path expected = Files.createFile(temporaryDirectory.resolve("server.jar"));

        assertThat(McpToolGateway.resolvePath("server.jar", workingDirectory)).isEqualTo(expected);
    }

    @Test
    void preservesAbsolutePath() throws IOException {
        Path workingDirectory = Files.createDirectory(temporaryDirectory.resolve("app"));
        Path absolutePath = Files.createFile(temporaryDirectory.resolve("absolute-server.jar"));

        assertThat(McpToolGateway.resolvePath(absolutePath.toString(), workingDirectory))
                .isEqualTo(absolutePath);
    }
}

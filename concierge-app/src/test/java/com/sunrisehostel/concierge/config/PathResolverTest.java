package com.sunrisehostel.concierge.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PathResolverTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void resolvesRelativePathAgainstWorkingDirectoryWhenItExists() throws IOException {
        Path workingDirectory = Files.createDirectory(temporaryDirectory.resolve("app"));
        Path expected = Files.createFile(workingDirectory.resolve("server.jar"));

        assertThat(PathResolver.resolve("server.jar", workingDirectory)).isEqualTo(expected);
    }

    @Test
    void resolvesRelativePathAgainstWorkingDirectoryParentWhenNeeded() throws IOException {
        Path workingDirectory = Files.createDirectory(temporaryDirectory.resolve("app"));
        Path expected = Files.createFile(temporaryDirectory.resolve("server.jar"));

        assertThat(PathResolver.resolve("server.jar", workingDirectory)).isEqualTo(expected);
    }

    @Test
    void preservesAbsolutePath() throws IOException {
        Path workingDirectory = Files.createDirectory(temporaryDirectory.resolve("app"));
        Path absolutePath = Files.createFile(temporaryDirectory.resolve("absolute-server.jar"));

        assertThat(PathResolver.resolve(absolutePath.toString(), workingDirectory))
                .isEqualTo(absolutePath);
    }

    @Test
    void resolvesOutputDirectoryFromRepositoryRootWhenStartedThere() throws IOException {
        Path projectRoot = createProjectRoot(temporaryDirectory.resolve("project"));

        assertThat(PathResolver.resolveOutputDirectory("traces", projectRoot))
                .isEqualTo(projectRoot.resolve("traces"));
    }

    @Test
    void resolvesOutputDirectoryFromConciergeAppToRepositoryRoot() throws IOException {
        Path projectRoot = createProjectRoot(temporaryDirectory.resolve("project"));
        Path workingDirectory = projectRoot.resolve("concierge-app");

        assertThat(PathResolver.resolveOutputDirectory("traces", workingDirectory))
                .isEqualTo(projectRoot.resolve("traces"));
    }

    @Test
    void preservesNormalizedAbsoluteOutputDirectory() throws IOException {
        Path workingDirectory = Files.createDirectory(temporaryDirectory.resolve("unrelated"));
        Path absolutePath = temporaryDirectory.resolve("absolute").resolve("..").resolve("traces");

        assertThat(PathResolver.resolveOutputDirectory(absolutePath.toString(), workingDirectory))
                .isEqualTo(temporaryDirectory.resolve("traces"));
    }

    @Test
    void resolvesOutputDirectoryInsideUnrelatedWorkingDirectory() throws IOException {
        Path workingDirectory = Files.createDirectory(temporaryDirectory.resolve("unrelated"));

        assertThat(PathResolver.resolveOutputDirectory("traces", workingDirectory))
                .isEqualTo(workingDirectory.resolve("traces"));
    }

    private static Path createProjectRoot(Path projectRoot) throws IOException {
        Files.createDirectories(projectRoot.resolve("concierge-app"));
        Files.createFile(projectRoot.resolve("pom.xml"));
        return projectRoot;
    }
}

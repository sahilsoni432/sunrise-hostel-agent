package com.sunrisehostel.concierge.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

public final class PathResolver {

    private PathResolver() {
    }

    public static Path resolve(String configured, Path workingDirectory) {
        Path configuredPath = Path.of(Objects.requireNonNull(configured, "configured"));
        Path workingDirectoryPath = workingDirectory.resolve(configuredPath).normalize();
        if (configuredPath.isAbsolute() || Files.exists(workingDirectoryPath)) {
            return workingDirectoryPath;
        }

        Path parentDirectory = workingDirectory.getParent();
        return (parentDirectory == null ? workingDirectoryPath : parentDirectory.resolve(configuredPath)).normalize();
    }

    public static Path resolveFromWorkingDirectory(String configured) {
        return resolve(configured, Path.of("").toAbsolutePath().normalize());
    }

    public static Path projectRoot(Path workingDirectory) {
        Path directory = Objects.requireNonNull(workingDirectory, "workingDirectory")
                .toAbsolutePath()
                .normalize();
        if (isProjectRoot(directory)) {
            return directory;
        }

        Path parentDirectory = directory.getParent();
        if (parentDirectory != null && isProjectRoot(parentDirectory)) {
            return parentDirectory;
        }
        return directory;
    }

    public static Path resolveOutputDirectory(String configured, Path workingDirectory) {
        Path configuredPath = Path.of(Objects.requireNonNull(configured, "configured"));
        if (configuredPath.isAbsolute()) {
            return configuredPath.normalize();
        }
        return projectRoot(workingDirectory).resolve(configuredPath).normalize();
    }

    private static boolean isProjectRoot(Path directory) {
        return Files.isRegularFile(directory.resolve("pom.xml"))
                && Files.isDirectory(directory.resolve("concierge-app"));
    }
}

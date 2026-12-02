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
}

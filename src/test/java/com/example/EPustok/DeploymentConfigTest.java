package com.example.EPustok;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Checks on the deployment files, read as text from the project root. */
class DeploymentConfigTest {

    /** The file without comment lines, so an explanation cannot satisfy or break a check. */
    private static String settings(String file) throws IOException {
        List<String> lines = Files.readAllLines(Path.of(file)).stream()
                .filter(line -> !line.strip().startsWith("#")).toList();
        return String.join("\n", lines);
    }

    @Test void theHostedDeploymentCannotEnableDemoData() throws IOException {
        String render = settings("render.yaml");
        assertFalse(render.contains("SPRING_PROFILES"), "render.yaml must not select a profile");
        assertFalse(render.toLowerCase().contains("demo"));
        assertFalse(settings("Dockerfile").contains("SPRING_PROFILES"));
        assertFalse(settings("src/main/resources/application.properties").contains("spring.profiles.active"));
    }

    @Test void healthChecksUseThePublicHealthEndpoint() throws IOException {
        assertTrue(settings("render.yaml").contains("healthCheckPath: /actuator/health"));
        assertTrue(settings("Dockerfile").contains("/actuator/health"));
    }
}

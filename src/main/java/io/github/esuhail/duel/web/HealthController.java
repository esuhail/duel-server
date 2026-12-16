package io.github.esuhail.duel.web;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Liveness check for the host's health probe and the load test.
 * A plain endpoint instead of Spring Actuator: one dependency fewer, and the
 * response shape is ours to define. Later it also reports DB reachability.
 */
@RestController
public class HealthController {
    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok");
    }
}

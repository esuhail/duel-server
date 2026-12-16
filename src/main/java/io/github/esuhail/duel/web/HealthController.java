package io.github.esuhail.duel.web;

import io.github.esuhail.duel.matchmaking.MatchmakingService;
import io.github.esuhail.duel.referee.MatchRegistry;
import io.github.esuhail.duel.ws.SessionRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Health check for the host's probe and uptime monitors, plus live counters
 * (connections, queue, matches) that the load test samples.
 *
 * A plain endpoint instead of Spring Actuator: one dependency fewer, and it
 * returns exactly what we need. 503 when the database is unreachable, so a
 * probe restarts or flags the instance.
 */
@RestController
public class HealthController {
    private final JdbcClient db;
    private final SessionRegistry sessions;
    private final MatchRegistry matches;
    private final MatchmakingService matchmaking;

    public HealthController(JdbcClient db, SessionRegistry sessions, MatchRegistry matches, MatchmakingService matchmaking) {
        this.db = db;
        this.sessions = sessions;
        this.matches = matches;
        this.matchmaking = matchmaking;
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        boolean dbUp;
        try {
            dbUp = db.sql("SELECT 1").query(Integer.class).single() == 1;
        } catch (RuntimeException e) {
            dbUp = false;
        }
        Runtime rt = Runtime.getRuntime();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", dbUp ? "ok" : "degraded");
        body.put("database", dbUp ? "up" : "down");
        body.put("connections", sessions.size());
        body.put("queued", matchmaking.queued());
        body.put("activeMatches", matches.activeMatches());
        body.put("heapUsedMb", (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024));
        return ResponseEntity.status(dbUp ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }
}

package io.github.esuhail.duel.identity;

import io.github.esuhail.duel.config.DuelProperties;
import io.github.esuhail.duel.persistence.PlayerRepository;
import io.github.esuhail.duel.persistence.PlayerRepository.Player;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** POST /guest {"nickname": "..."} creates a guest player and returns its token. */
@RestController
public class GuestController {
    /** Letters, digits, underscore; 3-16 chars. Keeps the leaderboard readable and free of markup. */
    static final Pattern NICKNAME = Pattern.compile("[A-Za-z0-9_]{3,16}");

    public record GuestRequest(String nickname) {}

    public record GuestResponse(long playerId, String nickname, int rating, String token) {}

    private final PlayerRepository players;
    private final TokenService tokens;
    private final RateLimiter limiter;

    public GuestController(PlayerRepository players, TokenService tokens, DuelProperties props, Clock clock) {
        this.players = players;
        this.tokens = tokens;
        this.limiter = new RateLimiter(props.guestsPerHourPerIp(), Duration.ofHours(1), clock);
    }

    @PostMapping("/guest")
    public ResponseEntity<?> create(@RequestBody(required = false) GuestRequest body, HttpServletRequest request) {
        String nick = body == null ? null : body.nickname();
        if (nick == null || !NICKNAME.matcher(nick).matches()) {
            return ResponseEntity.badRequest().body(Map.of("error", "bad_nickname",
                    "message", "3-16 letters, digits or underscores"));
        }
        if (!limiter.tryAcquire(request.getRemoteAddr())) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of("error", "rate_limited"));
        }
        Player p = players.create(nick);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new GuestResponse(p.id(), p.nickname(), p.rating(), tokens.issue(p.id(), p.nickname())));
    }

    @Scheduled(fixedDelay = 600_000)
    void evictIdle() {
        limiter.evictIdle();
    }
}

package io.github.esuhail.duel.config;

import io.github.esuhail.duel.referee.judge.RankedGames;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * All tunables in one typed place, bound from application.yml / environment
 * variables (e.g. DUEL_JWT_SECRET). Tests override timings to run fast.
 */
@ConfigurationProperties("duel")
public record DuelProperties(
        String jwtSecret,
        @DefaultValue("http://localhost:5173") List<String> allowedOrigins,
        @DefaultValue("3") int bestOf,
        @DefaultValue({"reaction", "math", "targets", "anagrams", "memory"}) List<String> games,
        /* Countdown shown before each round. */
        @DefaultValue("3s") Duration countdown,
        /* Pause on the round-result screen before the next round. */
        @DefaultValue("4s") Duration betweenRounds,
        /* Both players must send "ready" within this, or the absent one forfeits. */
        @DefaultValue("20s") Duration readyTimeout,
        /* How long a dropped player has to reconnect before forfeiting. */
        @DefaultValue("30s") Duration reconnectGrace,
        /* Sockets silent for longer than this are treated as dropped. */
        @DefaultValue("15s") Duration heartbeatTimeout,
        @DefaultValue("250ms") Duration matchmakingTick,
        /* Guest accounts one IP may create per hour. */
        @DefaultValue("10") int guestsPerHourPerIp) {

    public DuelProperties {
        if (jwtSecret == null || jwtSecret.length() < 32) {
            throw new IllegalArgumentException("duel.jwt-secret (DUEL_JWT_SECRET) must be at least 32 characters");
        }
        if (bestOf != 3 && bestOf != 5) throw new IllegalArgumentException("duel.best-of must be 3 or 5");
        RankedGames.rules(games); // fails fast on an unknown game id
    }
}

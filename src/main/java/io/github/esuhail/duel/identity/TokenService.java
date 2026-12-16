package io.github.esuhail.duel.identity;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import io.github.esuhail.duel.config.DuelProperties;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Guest identity as a signed token (JWT, HMAC-SHA256).
 *
 * Why a JWT instead of a session table: the token carries the player id and
 * the server's signature, so checking it is a hash computation with no database
 * read on every WebSocket connect. The cost is that a token can't be revoked
 * before it expires; for anonymous guest accounts with nothing of value behind
 * them, that's acceptable. Losing the token means losing the guest account,
 * which is the deal with guest accounts.
 */
@Service
public class TokenService {
    public static final String ISSUER = "duel-server";
    public static final Duration LIFETIME = Duration.ofDays(180);

    public record Identity(long playerId, String nickname) {}

    private final Algorithm algorithm;
    private final JWTVerifier verifier;
    private final Clock clock;

    public TokenService(DuelProperties props, Clock clock) {
        this.algorithm = Algorithm.HMAC256(props.jwtSecret());
        // Verify expiry against the injected clock, not the system clock, so it's testable.
        this.verifier = ((JWTVerifier.BaseVerification) JWT.require(algorithm).withIssuer(ISSUER)).build(clock);
        this.clock = clock;
    }

    public String issue(long playerId, String nickname) {
        return JWT.create()
                .withIssuer(ISSUER)
                .withSubject(Long.toString(playerId))
                .withClaim("nick", nickname)
                .withIssuedAt(clock.instant())
                .withExpiresAt(clock.instant().plus(LIFETIME))
                .sign(algorithm);
    }

    /** Empty for a missing, forged, tampered or expired token. */
    public Optional<Identity> verify(String token) {
        if (token == null || token.isBlank()) return Optional.empty();
        try {
            DecodedJWT jwt = verifier.verify(token);
            return Optional.of(new Identity(Long.parseLong(jwt.getSubject()), jwt.getClaim("nick").asString()));
        } catch (JWTVerificationException | NumberFormatException e) {
            return Optional.empty();
        }
    }
}

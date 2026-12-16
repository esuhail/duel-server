package io.github.esuhail.duel.ws;

import io.github.esuhail.duel.identity.TokenService;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Authenticates before the WebSocket upgrade. Browsers can't set headers on a
 * WebSocket request, so the token travels as {@code ?token=...}. Rejecting
 * here (401, no upgrade) means an unauthenticated client never gets a socket.
 */
public class TokenHandshakeInterceptor implements HandshakeInterceptor {
    static final String IDENTITY = "duel.identity";

    private final TokenService tokens;

    public TokenHandshakeInterceptor(TokenService tokens) {
        this.tokens = tokens;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                   Map<String, Object> attributes) {
        String token = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("token");
        var identity = tokens.verify(token);
        if (identity.isEmpty()) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        attributes.put(IDENTITY, identity.get());
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler, Exception e) {}
}

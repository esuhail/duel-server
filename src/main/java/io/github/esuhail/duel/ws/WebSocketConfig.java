package io.github.esuhail.duel.ws;

import io.github.esuhail.duel.config.DuelProperties;
import io.github.esuhail.duel.identity.TokenService;
import io.github.esuhail.duel.protocol.MessageCodec;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {
    private final RankedSocketHandler handler;
    private final TokenService tokens;
    private final DuelProperties props;

    public WebSocketConfig(RankedSocketHandler handler, TokenService tokens, DuelProperties props) {
        this.handler = handler;
        this.tokens = tokens;
        this.props = props;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws")
                .addInterceptors(new TokenHandshakeInterceptor(tokens))
                // Only our frontend's pages may open sockets (blocks other sites from using a visitor's token).
                .setAllowedOrigins(props.allowedOrigins().toArray(String[]::new));
    }

    /** The container drops frames bigger than this before our code ever parses them. */
    @Bean
    ServletServerContainerFactoryBean webSocketContainer() {
        var factory = new ServletServerContainerFactoryBean();
        factory.setMaxTextMessageBufferSize(MessageCodec.MAX_MESSAGE_CHARS * 2);
        factory.setMaxSessionIdleTimeout(props.heartbeatTimeout().toMillis() * 4);
        return factory;
    }
}

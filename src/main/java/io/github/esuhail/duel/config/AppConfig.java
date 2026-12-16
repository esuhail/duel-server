package io.github.esuhail.duel.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class AppConfig implements WebMvcConfigurer {
    private final DuelProperties props;

    public AppConfig(DuelProperties props) {
        this.props = props;
    }

    /** Injected everywhere instead of calling Instant.now(), so tests can control time. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** The frontend is served from another origin (GitHub Pages), so REST calls need CORS. */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**").allowedOrigins(props.allowedOrigins().toArray(String[]::new)).allowedMethods("GET", "POST");
    }
}

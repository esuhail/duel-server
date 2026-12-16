package io.github.esuhail.duel.web;

import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * This server is an API; people play on the website. Anyone who opens the
 * server's address in a browser is sent to the game's Ranked screen instead of
 * a bare 404.
 */
@RestController
public class RootController {
    static final URI GAME = URI.create("https://playduel.github.io/#/ranked");

    @GetMapping("/")
    public ResponseEntity<Void> root() {
        return ResponseEntity.status(HttpStatus.FOUND).location(GAME).build();
    }
}

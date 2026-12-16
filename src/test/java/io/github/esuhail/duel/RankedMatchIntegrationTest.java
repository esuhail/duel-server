package io.github.esuhail.duel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * End to end over real sockets and a real Postgres: two bot clients sign up,
 * queue, get matched, play a full ranked match, and the ratings land in the
 * database and on the leaderboard.
 *
 * The server's clock is swapped for one the test can push forward, so the bots
 * can "wait out" the reaction game's flash delays instantly while the timers
 * (countdown etc., shortened by properties) still run for real.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "duel.games=reaction",
        "duel.countdown=100ms",
        "duel.between-rounds=100ms",
        "duel.allowed-origins=http://localhost",
})
@Import({TestcontainersConfig.class, RankedMatchIntegrationTest.ClockConfig.class})
class RankedMatchIntegrationTest {
    static final ObjectMapper JSON = new ObjectMapper();

    /** Real time plus an offset the test can bump. */
    static final class ShiftableClock extends Clock {
        final AtomicLong offsetMs = new AtomicLong();

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.now().plusMillis(offsetMs.get()); }

        void advance(Duration d) { offsetMs.addAndGet(d.toMillis()); }
    }

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        ShiftableClock testClock() {
            return new ShiftableClock();
        }
    }

    @LocalServerPort int port;
    @Autowired TestRestTemplate http;
    @Autowired ShiftableClock clock;

    /** A scripted client: records everything it receives. */
    final class Bot extends TextWebSocketHandler {
        final BlockingQueue<JsonNode> inbox = new LinkedBlockingQueue<>();
        final long id;
        final String token;
        WebSocketSession session;

        Bot(String nickname) {
            ResponseEntity<JsonNode> r = http.postForEntity("/guest", Map.of("nickname", nickname), JsonNode.class);
            assertEquals(HttpStatus.CREATED, r.getStatusCode());
            id = r.getBody().get("playerId").asLong();
            token = r.getBody().get("token").asText();
        }

        Bot connect() throws Exception {
            WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
            headers.setOrigin("http://localhost");
            session = new StandardWebSocketClient()
                    .execute(this, headers, URI.create("ws://localhost:" + port + "/ws?token=" + token))
                    .get(5, TimeUnit.SECONDS);
            assertEquals("welcome", await("welcome").get("type").asText());
            return this;
        }

        @Override
        protected void handleTextMessage(WebSocketSession s, TextMessage m) throws Exception {
            inbox.add(JSON.readTree(m.getPayload()));
        }

        void send(String json) throws Exception {
            synchronized (this) {
                session.sendMessage(new TextMessage(json));
            }
        }

        /** Next message of {@code type}, skipping others. */
        JsonNode await(String type) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (System.nanoTime() < deadline) {
                JsonNode n = inbox.poll(100, TimeUnit.MILLISECONDS);
                if (n != null && n.get("type").asText().equals(type)) return n;
            }
            throw new AssertionError("timed out waiting for " + type);
        }

        void react(JsonNode roundStart, int ms) throws Exception {
            send("{\"type\":\"answer\",\"round\":%d,\"attempt\":%d,\"payload\":{\"timesMs\":[%d,%d,%d]}}"
                    .formatted(roundStart.get("round").asInt(), roundStart.get("attempt").asInt(), ms, ms, ms));
        }
    }

    @Test
    void twoBotsPlayAFullRankedMatchAndRatingsAreSaved() throws Exception {
        Bot alice = new Bot("int_alice").connect();
        Bot bob = new Bot("int_bob").connect();
        alice.send("{\"type\":\"queueJoin\"}");
        bob.send("{\"type\":\"queueJoin\"}");
        JsonNode found = alice.await("matchFound");
        assertEquals("int_bob", found.get("opponent").get("nickname").asText());
        bob.await("matchFound");
        alice.send("{\"type\":\"ready\"}");
        bob.send("{\"type\":\"ready\"}");

        for (int round = 1; round <= 2; round++) {
            JsonNode rs = alice.await("roundStart");
            assertEquals(rs.get("seed"), bob.await("roundStart").get("seed"), "same puzzle for both");
            Thread.sleep(150); // let the real countdown pass
            clock.advance(Duration.ofSeconds(15)); // ...and the flash delays, on the server's clock
            alice.react(rs, 210);
            bob.react(rs, 320);
            assertEquals("you", alice.await("roundResult").get("winner").asText());
        }

        JsonNode over = alice.await("matchOver");
        assertEquals("you", over.get("winner").asText());
        assertEquals(16, over.get("ratingChange").asInt());
        assertEquals(-16, bob.await("matchOver").get("ratingChange").asInt());

        JsonNode profile = http.getForObject("/players/" + alice.id, JsonNode.class);
        assertEquals(1016, profile.get("rating").asInt());
        assertEquals(1, profile.get("wins").asInt());
        assertEquals("int_bob", profile.get("recent").get(0).get("opponentNickname").asText());
        JsonNode board = http.getForObject("/leaderboard?limit=5", JsonNode.class);
        assertTrue(board.size() >= 2);
        assertTrue(board.get(0).get("rating").asInt() >= board.get(1).get("rating").asInt());
    }

    @Test
    void cheatingAndBadInputIsRejected() throws Exception {
        Bot carol = new Bot("int_carol").connect();
        Bot dave = new Bot("int_dave").connect();
        Bot mallory = new Bot("int_mallory").connect();

        // Junk and self-reported scores aren't part of the protocol.
        mallory.send("not json");
        assertEquals("bad_json", mallory.await("error").get("code").asText());
        mallory.send("{\"type\":\"score\",\"value\":0}");
        assertEquals("unknown_type", mallory.await("error").get("code").asText());

        carol.send("{\"type\":\"queueJoin\"}");
        dave.send("{\"type\":\"queueJoin\"}");
        carol.await("matchFound");
        dave.await("matchFound");
        carol.send("{\"type\":\"ready\"}");
        dave.send("{\"type\":\"ready\"}");
        JsonNode rs = carol.await("roundStart");
        dave.await("roundStart");

        // Mallory isn't in that match: answers only ever reach the sender's own match.
        mallory.react(rs, 150);
        assertEquals("no_match", mallory.await("error").get("code").asText());

        // Answer before the countdown ends.
        carol.react(rs, 200);
        assertEquals("early", carol.await("answerAck").get("reason").asText());

        Thread.sleep(150);
        clock.advance(Duration.ofSeconds(15));
        dave.react(rs, 40); // impossible reaction time
        JsonNode ack = dave.await("answerAck");
        assertFalse(ack.get("accepted").asBoolean());
        assertEquals("impossible_reaction", ack.get("reason").asText());

        // Answer for a round that isn't the current one.
        dave.send("{\"type\":\"answer\",\"round\":1,\"attempt\":7,\"payload\":{\"timesMs\":[200,200,200]}}");
        assertEquals("stale_round", dave.await("answerAck").get("reason").asText());

        carol.send("{\"type\":\"quit\"}");
        assertEquals("forfeit", dave.await("matchOver").get("reason").asText());
    }

    @Test
    void handshakeWithoutValidTokenIsRefused() {
        WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
        headers.setOrigin("http://localhost");
        assertThrows(Exception.class, () -> new StandardWebSocketClient()
                .execute(new TextWebSocketHandler(), headers, URI.create("ws://localhost:" + port + "/ws?token=forged"))
                .get(5, TimeUnit.SECONDS));
    }

    @Test
    void secondConnectionReplacesTheFirst() throws Exception {
        Bot erin = new Bot("int_erin").connect();
        WebSocketSession first = erin.session;
        erin.connect();
        long deadline = System.currentTimeMillis() + 5000;
        while (first.isOpen() && System.currentTimeMillis() < deadline) Thread.sleep(50);
        assertFalse(first.isOpen(), "old socket closed");
        assertNotNull(erin.session);
        erin.send("{\"type\":\"ping\",\"t0\":1}");
        assertEquals(1, erin.await("pong").get("t0").asInt());
        erin.session.close(CloseStatus.NORMAL);
    }
}

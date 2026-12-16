package io.github.esuhail.duel.game;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.esuhail.duel.game.puzzle.Anagrams;
import io.github.esuhail.duel.game.puzzle.Memory;
import io.github.esuhail.duel.game.puzzle.QuickMath;
import io.github.esuhail.duel.game.puzzle.Reaction;
import io.github.esuhail.duel.game.puzzle.TargetTap;
import io.github.esuhail.duel.match.Match;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Checks the Java RNG and puzzle generators against ranked-vectors.json, which the
 * frontend's TypeScript code generates (src/core/rankedVectors.test.ts in duel).
 * The frontend checks the same file, so neither side can drift silently.
 */
class CrossLanguageVectorsTest {
    static final ObjectMapper JSON = new ObjectMapper();
    static JsonNode v;

    @BeforeAll
    static void load() throws IOException {
        try (InputStream in = CrossLanguageVectorsTest.class.getResourceAsStream("/ranked-vectors.json")) {
            v = JSON.readTree(in);
        }
    }

    @Test
    void mulberry32() {
        for (JsonNode c : v.get("mulberry32")) {
            Rng r = new Rng(c.get("seed").asLong());
            for (JsonNode f : c.get("floats")) assertEquals(f.asDouble(), r.next(), "seed " + c.get("seed"));
        }
    }

    @Test
    void nextInt() {
        for (JsonNode c : v.get("rngInt")) {
            Rng r = new Rng(c.get("seed").asLong());
            int min = c.get("min").asInt(), max = c.get("max").asInt();
            for (JsonNode x : c.get("values")) assertEquals(x.asInt(), r.nextInt(min, max));
        }
    }

    @Test
    void shuffle() {
        for (JsonNode c : v.get("shuffle")) {
            assertEquals(strings(c.get("result")), new Rng(c.get("seed").asLong()).shuffle(strings(c.get("items"))));
        }
    }

    @Test
    void hashAndDerive() {
        for (JsonNode c : v.get("hashString")) {
            assertEquals(c.get("hash").asLong(), Rng.hashString(c.get("input").asText()));
        }
        for (JsonNode c : v.get("deriveSeed")) {
            List<Object> parts = new ArrayList<>();
            for (JsonNode p : c.get("parts")) parts.add(p.isTextual() ? p.asText() : (Object) p.asLong());
            assertEquals(c.get("seed").asLong(), Rng.deriveSeed(parts.toArray()));
        }
    }

    @Test
    void gameOrderAndRoundSeeds() {
        for (JsonNode c : v.get("gameForRound")) {
            List<String> games = strings(c.get("games"));
            JsonNode rounds = c.get("rounds");
            for (int i = 0; i < rounds.size(); i++) {
                assertEquals(rounds.get(i).asText(), Match.gameForRound(c.get("matchSeed").asLong(), i + 1, games));
            }
        }
        for (JsonNode c : v.get("seedForRound")) {
            assertEquals(c.get("seed").asLong(),
                    Match.seedForRound(c.get("matchSeed").asLong(), c.get("round").asInt(), c.get("attempt").asInt()));
        }
    }

    @Test
    void dictionaryMatchesFrontend() {
        List<String> words = new ArrayList<>(Anagrams.DICT);
        words.sort(null);
        JsonNode d = v.get("dictionary");
        assertEquals(d.get("words").asInt(), words.size());
        assertEquals(d.get("hash").asLong(), Rng.hashString(String.join(" ", words)));
    }

    @Test
    void reaction() {
        checkPuzzles("reaction", Reaction::create);
    }

    @Test
    void quickMath() {
        checkPuzzles("math", QuickMath::create);
    }

    @Test
    void targetTap() {
        checkPuzzles("targets", TargetTap::create);
    }

    @Test
    void anagrams() {
        checkPuzzles("anagrams", Anagrams::create);
    }

    @Test
    void memory() {
        checkPuzzles("memory", Memory::create);
    }

    /** Serialize the Java puzzle with Jackson and compare JSON trees: records map to the same field names as the TS objects. */
    private static void checkPuzzles(String game, Function<Long, Object> create) {
        for (JsonNode c : v.get("puzzles").get(game)) {
            long seed = c.get("seed").asLong();
            assertEquals(c.get("puzzle"), JSON.valueToTree(create.apply(seed)), game + " seed " + seed);
        }
    }

    private static List<String> strings(JsonNode arr) {
        List<String> out = new ArrayList<>();
        arr.forEach(n -> out.add(n.asText()));
        return out;
    }
}

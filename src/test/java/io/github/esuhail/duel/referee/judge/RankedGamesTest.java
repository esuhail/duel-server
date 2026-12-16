package io.github.esuhail.duel.referee.judge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.esuhail.duel.game.puzzle.QuickMath;
import io.github.esuhail.duel.match.Match.Better;
import io.github.esuhail.duel.referee.judge.Judge.Verdict;
import java.util.List;
import org.junit.jupiter.api.Test;

class RankedGamesTest {
    final ObjectMapper json = new ObjectMapper();

    @Test
    void rulesMatchFrontendScoringDirection() {
        assertEquals(List.of(Better.LOWER, Better.HIGHER, Better.LOWER, Better.HIGHER, Better.HIGHER),
                RankedGames.rules(RankedGames.ALL).stream().map(r -> r.better()).toList());
        assertThrows(IllegalArgumentException.class, () -> RankedGames.newJudge("pong", 1));
    }

    @Test
    void routesPayloadsToJudges() throws Exception {
        Judge math = RankedGames.newJudge("math", 7);
        assertInstanceOf(MathJudge.class, math);
        int answer = QuickMath.create(7).get(0).answer();
        assertEquals(Verdict.OK, RankedGames.submit(math, json.readTree("{\"value\":" + answer + "}"), 2000));
        assertEquals(1, math.score());
    }

    @Test
    void malformedPayloadsAreRejectedNotThrown() throws Exception {
        Verdict bad = Verdict.reject("bad_payload");
        assertEquals(bad, RankedGames.submit(RankedGames.newJudge("math", 1), json.readTree("{\"value\":\"12\"}"), 1000));
        assertEquals(bad, RankedGames.submit(RankedGames.newJudge("anagrams", 1), json.readTree("{\"word\":5}"), 1000));
        assertEquals(bad, RankedGames.submit(RankedGames.newJudge("memory", 1), json.readTree("{\"colors\":[1,2]}"), 1000));
        assertEquals(bad, RankedGames.submit(RankedGames.newJudge("reaction", 1), json.readTree("{\"timesMs\":[1,2,3,4]}"), 1000));
        assertEquals(bad, RankedGames.submit(RankedGames.newJudge("targets", 1), json.readTree("{\"hitsMs\":[1.5]}"), 1000));
        assertEquals(bad, RankedGames.submit(RankedGames.newJudge("targets", 1), json.readTree("{}"), 1000));
    }
}

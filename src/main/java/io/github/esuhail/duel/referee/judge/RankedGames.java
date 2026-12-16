package io.github.esuhail.duel.referee.judge;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.esuhail.duel.match.Match.Better;
import io.github.esuhail.duel.match.Match.GameRule;
import io.github.esuhail.duel.referee.judge.Judge.Verdict;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.LongFunction;

/**
 * The games ranked play uses, and the bridge from JSON payloads to judges.
 *
 * Only these five: their results can be regenerated or bounded on the server.
 * Duel's other games (live head-to-head games, typing, etc.) stay in friend
 * matches until they get server-side checks too.
 */
public final class RankedGames {
    private RankedGames() {}

    private record Spec(Better better, LongFunction<Judge> judge) {}

    private static final Map<String, Spec> SPECS = Map.of(
            "reaction", new Spec(Better.LOWER, ReactionJudge::new),
            "math", new Spec(Better.HIGHER, MathJudge::new),
            "targets", new Spec(Better.LOWER, TargetsJudge::new),
            "anagrams", new Spec(Better.HIGHER, AnagramsJudge::new),
            "memory", new Spec(Better.HIGHER, MemoryJudge::new));

    /** Same order as the frontend registry, which game order depends on. */
    public static final List<String> ALL = List.of("reaction", "math", "targets", "anagrams", "memory");

    public static List<GameRule> rules(List<String> ids) {
        return ids.stream().map(id -> new GameRule(id, spec(id).better())).toList();
    }

    public static Judge newJudge(String gameId, long seed) {
        return spec(gameId).judge().apply(seed);
    }

    private static Spec spec(String id) {
        Spec s = SPECS.get(id);
        if (s == null) throw new IllegalArgumentException("not a ranked game: " + id);
        return s;
    }

    /**
     * Unpack a client payload and hand it to the right judge. Shapes:
     * math {value:int}, anagrams {word:string}, memory {colors:[string]},
     * reaction {timesMs:[int]}, targets {hitsMs:[int]}.
     */
    public static Verdict submit(Judge judge, JsonNode payload, long elapsedMs) {
        return switch (judge) {
            case MathJudge j -> {
                JsonNode v = payload.get("value");
                yield v != null && v.isInt() ? j.submit(v.asInt(), elapsedMs) : Verdict.reject("bad_payload");
            }
            case AnagramsJudge j -> {
                JsonNode w = payload.get("word");
                yield w != null && w.isTextual() && w.asText().length() <= 16 ? j.submit(w.asText(), elapsedMs) : Verdict.reject("bad_payload");
            }
            case MemoryJudge j -> {
                List<String> colors = strings(payload.get("colors"), 30);
                yield colors == null ? Verdict.reject("bad_payload") : j.submit(colors, elapsedMs);
            }
            case ReactionJudge j -> {
                List<Integer> times = ints(payload.get("timesMs"), 3);
                yield times == null ? Verdict.reject("bad_payload") : j.submit(times, elapsedMs);
            }
            case TargetsJudge j -> {
                List<Integer> hits = ints(payload.get("hitsMs"), 15);
                yield hits == null ? Verdict.reject("bad_payload") : j.submit(hits, elapsedMs);
            }
            default -> throw new IllegalStateException("unknown judge " + judge.getClass());
        };
    }

    private static List<String> strings(JsonNode arr, int max) {
        if (arr == null || !arr.isArray() || arr.size() > max) return null;
        List<String> out = new ArrayList<>();
        for (JsonNode n : arr) {
            if (!n.isTextual() || n.asText().length() > 10) return null;
            out.add(n.asText());
        }
        return out;
    }

    private static List<Integer> ints(JsonNode arr, int max) {
        if (arr == null || !arr.isArray() || arr.size() > max) return null;
        List<Integer> out = new ArrayList<>();
        for (JsonNode n : arr) {
            if (!n.isInt()) return null;
            out.add(n.asInt());
        }
        return out;
    }
}

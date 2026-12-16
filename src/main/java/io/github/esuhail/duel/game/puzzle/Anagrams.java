package io.github.esuhail.duel.game.puzzle;

import io.github.esuhail.duel.game.Rng;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Port of src/games/anagrams/puzzle.ts.
 *
 * The word lists are copied from the frontend into src/main/resources/anagrams/.
 * The test vectors include a hash of the dictionary, so a list updated on one
 * side only fails the build.
 */
public final class Anagrams {
    public static final int MIN_LEN = 3;
    public static final Map<Integer, Integer> POINTS = Map.of(3, 100, 4, 400, 5, 1200, 6, 2000);

    /** Unordered: answers are sorted, so iteration order never reaches the client. */
    public static final Set<String> DICT = Set.copyOf(readWords("anagrams/words.txt"));
    private static final List<String> BASES = List.copyOf(readWords("anagrams/bases.txt"));

    /** Longest first, then alphabetical (JS localeCompare equals ordinal order for a-z). */
    private static final Comparator<String> ANSWER_ORDER =
            Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder());

    public record Puzzle(List<String> letters, List<String> answers) {}

    private Anagrams() {}

    public static Puzzle create(long seed) {
        Rng rng = new Rng(seed);
        String base = rng.pick(BASES);
        List<String> baseLetters = Arrays.asList(base.split(""));
        List<String> letters;
        do letters = rng.shuffle(baseLetters);
        while (String.join("", letters).equals(base));
        List<String> finalLetters = List.copyOf(letters);
        List<String> answers = DICT.stream().filter(w -> canSpell(w, finalLetters)).sorted(ANSWER_ORDER).toList();
        return new Puzzle(finalLetters, answers);
    }

    /** Can {@code word} be spelled from {@code letters}, each tile used at most once? */
    public static boolean canSpell(String word, List<String> letters) {
        int[] pool = counts(String.join("", letters));
        int[] need = counts(word);
        for (int i = 0; i < 26; i++) if (need[i] > pool[i]) return false;
        return true;
    }

    private static int[] counts(String w) {
        int[] c = new int[26];
        for (int i = 0; i < w.length(); i++) {
            int idx = w.charAt(i) - 'a';
            if (idx < 0 || idx >= 26) return new int[] {Integer.MAX_VALUE}; // never spellable
            c[idx]++;
        }
        return c;
    }

    private static List<String> readWords(String resource) {
        try (InputStream in = Anagrams.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException("missing resource " + resource);
            String raw = new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
            return new ArrayList<>(new LinkedHashSet<>(Arrays.asList(raw.split(" "))));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

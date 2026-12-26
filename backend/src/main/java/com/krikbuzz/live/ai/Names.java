package com.krikbuzz.live.ai;

import java.text.Normalizer;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Resolve model-extracted mentions to known roster entries. Never print a supplied name. */
final class Names {
    private static final Map<String, String> ALIASES = Map.of("ind", "india", "aus", "australia",
            "aussies", "australia", "australian", "australia", "indian", "india");

    private Names() {}

    static String normalize(String raw) {
        return Normalizer.normalize(raw, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT)
                .replaceAll("\\p{M}+", "").replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }

    static List<String> resolve(String mention, Collection<String> roster) {
        String key = normalize(mention);
        String input = ALIASES.getOrDefault(key, key);
        int best = input.length() >= 9 ? 2 : input.length() >= 4 ? 1 : 0;
        var result = new java.util.ArrayList<String>();
        for (String name : roster) {
            String full = normalize(name);
            int edits = distance(input, full);
            if (!input.contains(" ")) {
                for (String part : full.split(" ")) edits = Math.min(edits, distance(input, part));
            }
            if (edits > best) continue;
            if (edits < best) result.clear();
            result.add(name);
            best = edits;
        }
        return List.copyOf(result);
    }

    // Bounded by 60 input characters and short fictional roster names. Include adjacent transpositions.
    private static int distance(String a, String b) {
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) d[i][0] = i;
        for (int j = 0; j <= b.length(); j++) d[0][j] = j;
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int replace = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                d[i][j] = Math.min(d[i - 1][j - 1] + replace, 1 + Math.min(d[i - 1][j], d[i][j - 1]));
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    d[i][j] = Math.min(d[i][j], 1 + d[i - 2][j - 2]);
                }
            }
        }
        return d[a.length()][b.length()];
    }
}

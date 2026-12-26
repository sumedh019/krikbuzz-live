package com.krikbuzz.live.ai;

import com.krikbuzz.live.match.BallEvent;

import java.util.List;
import java.util.Map;

/** Gemini composes a line in a closed vocabulary derived from this one delivery. */
public record Commentary(String type, String matchId, long seq, String source, String text) {
    public static String fallback(BallEvent ball) {
        return switch (ball.outcome()) {
            case BOWLED -> ball.bowler() + " bowls " + ball.batter();
            case DOT -> "No run";
            case SINGLE -> "One run";
            case DOUBLE -> "Two runs";
            case TRIPLE -> "Three runs";
            case FOUR -> "Four";
            case SIX -> "Six";
            case WIDE -> "Wide, one extra";
            case NO_BALL -> "No-ball, one extra";
            case BYE -> "One bye";
            case LEG_BYE -> "One leg bye";
        };
    }

    static Commentary generate(BallEvent ball, AiProvider provider) {
        String batter = ball.batter();
        String bowler = ball.bowler();
        String action = switch (ball.outcome()) {
            case BOWLED -> batter + " is bowled by " + bowler;
            case DOT -> bowler + " keeps " + batter + " scoreless this ball";
            case SINGLE -> batter + " takes a single";
            case DOUBLE -> batter + " takes two";
            case TRIPLE -> batter + " takes three";
            case FOUR -> "Four for " + batter;
            case SIX -> "Six for " + batter;
            case WIDE -> bowler + " sends down a wide";
            case NO_BALL -> "No-ball from " + bowler;
            case BYE -> "A bye adds one to the total";
            case LEG_BYE -> "A leg bye adds one to the total";
        };
        var score = ball.scoreboard();
        String total = score.battingTeam() + " " + score.runs() + "/" + score.wickets();
        var openings = List.of(action, bowler + " to " + batter + " — " + fallback(ball));
        var endings = List.of(total, total + " after " + score.overs() + " overs",
                "The score is " + total);
        var schema = Map.<String, Object>of("type", "OBJECT", "required", List.of("line"),
                "properties", Map.of("line", Map.of("type", "STRING")));
        var result = provider.generateJson("""
                Write one concise live cricket commentary line. Use only this delivery's facts.
                Compose exactly one opening and one ending copied verbatim from their lists.
                Join them with either ". ", "! " or " — ". Avoid repeating names.
                Do not add any other punctuation or words. Return JSON with one field, line.
                """, "Openings:\n" + String.join("\n", openings) + "\nEndings:\n" + String.join("\n", endings), schema);
        if (result == null || result.size() != 1 || !result.path("line").isTextual()) throw new AiProvider.Unavailable();
        String line = result.get("line").textValue();
        for (String opening : openings) {
            for (String separator : List.of(". ", "! ", " — ")) {
                String prefix = opening + separator;
                if (line.startsWith(prefix) && endings.contains(line.substring(prefix.length()))) {
                    return new Commentary("commentary", ball.matchId(), ball.seq(), "AI", line);
                }
            }
        }
        throw new AiProvider.Unavailable();
    }
}

package com.krikbuzz.live.ai;

import com.krikbuzz.live.match.BallEvent;
import com.krikbuzz.live.match.Outcome;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import static com.krikbuzz.live.ai.CricketQuery.*;

/** Calculations on a filtered set of delivery attempts in sequence order. */
final class Figures {
    private final List<BallEvent> balls;
    private final Role role;
    private final boolean individual;

    Figures(List<BallEvent> balls, Role role, boolean individual) {
        this.balls = balls;
        this.role = role;
        this.individual = individual;
    }

    private int sum(ToIntFunction<BallEvent> f) {
        return balls.stream().mapToInt(f).sum();
    }

    private int runs(BallEvent b) {
        if (role == Role.BOWLER) {
            return b.outcome() == Outcome.BYE || b.outcome() == Outcome.LEG_BYE ? 0 : b.runs() + b.extras();
        }
        return individual ? b.runs() : b.runs() + b.extras();
    }

    private int legal() {
        return sum(b -> b.legalDelivery() ? 1 : 0);
    }

    private int faced() {
        return sum(b -> b.outcome() == Outcome.WIDE ? 0 : 1);
    }

    private int contribution(BallEvent b, Metric metric) {
        return switch (metric) {
            case RUNS -> runs(b);
            case WICKETS -> b.wicket() ? 1 : 0;
            case DOTS -> b.legalDelivery() && b.runs() + b.extras() == 0 ? 1 : 0;
            case BALLS -> (individual && role == Role.BATTER ? b.outcome() != Outcome.WIDE : b.legalDelivery()) ? 1 : 0;
            case EXTRAS -> b.extras();
            case BOUNDARIES -> b.outcome() == Outcome.FOUR || b.outcome() == Outcome.SIX ? 1 : 0;
            case FOURS -> b.outcome() == Outcome.FOUR ? 1 : 0;
            case SIXES -> b.outcome() == Outcome.SIX ? 1 : 0;
            case SINGLES -> b.outcome() == Outcome.SINGLE ? 1 : 0;
            case DOUBLES -> b.outcome() == Outcome.DOUBLE ? 1 : 0;
            case TRIPLES -> b.outcome() == Outcome.TRIPLE ? 1 : 0;
            case WIDES -> b.outcome() == Outcome.WIDE ? 1 : 0;
            case NO_BALLS -> b.outcome() == Outcome.NO_BALL ? 1 : 0;
            case BYES -> b.outcome() == Outcome.BYE ? 1 : 0;
            case LEG_BYES -> b.outcome() == Outcome.LEG_BYE ? 1 : 0;
            default -> throw new IllegalArgumentException("Not a counting metric");
        };
    }

    private int count(Metric metric) {
        return sum(b -> contribution(b, metric));
    }

    private double value(Metric metric) {
        return switch (metric) {
            case STRIKE_RATE -> faced() == 0 ? Double.NaN : 100.0 * sum(BallEvent::runs) / faced();
            case ECONOMY, RUN_RATE -> legal() == 0 ? Double.NaN : 6.0 * sum(this::runs) / legal();
            default -> count(metric);
        };
    }

    private String name(BallEvent b) {
        return role == Role.BOWLER ? b.bowler() : b.batter();
    }

    private Map<String, List<BallEvent>> players() {
        return balls.stream().collect(Collectors.groupingBy(this::name, LinkedHashMap::new, Collectors.toList()));
    }

    String leaders(Metric metric) {
        var values = new LinkedHashMap<String, Figures>();
        players().forEach((player, attempts) -> values.put(player, new Figures(attempts, role, true)));
        double best = values.values().stream().mapToDouble(f -> f.value(metric))
                .filter(Double::isFinite).max().orElse(Double.NaN);
        if (!Double.isFinite(best)) return null;
        if (best == 0 && metric == Metric.WICKETS) return "No wickets have fallen.";
        if (best == 0 && metric != Metric.RUNS && metric != Metric.ECONOMY) return null;
        boolean batting = metric == Metric.RUNS && role == Role.BATTER;
        String heading = batting ? "Top scoring" : "Most " + label(metric);
        return values.entrySet().stream().filter(e -> e.getValue().value(metric) == best)
                .map(e -> e.getKey() + " (" + (batting ? (int) best + " off " + e.getValue().faced() : format(best)) + ")")
                .collect(Collectors.joining(", ", heading + ": ", "."));
    }

    String occurrence(Metric metric, Operation op) {
        var ordered = op == Operation.FIRST ? balls : balls.reversed();
        for (var b : ordered) {
            if (contribution(b, metric) == 0) continue;
            return "Ball #" + b.seq() + ", over " + b.over() + " — " + b.bowler() + " to " + b.batter()
                    + ", " + b.outcome().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ') + ".";
        }
        return null;
    }

    String total(Metric metric) {
        if (metric == Metric.SCORE) return count(Metric.RUNS) + "/" + count(Metric.WICKETS);
        double result = value(metric);
        if (!Double.isFinite(result)) return null;
        return switch (metric) {
            case BOUNDARIES -> "Boundaries: " + (int) result + " (fours: " + count(Metric.FOURS)
                    + ", sixes: " + count(Metric.SIXES) + ").";
            case WICKETS -> {
                if (individual) yield "Wickets: " + (int) result + ".";
                if (result == 0) yield "No wickets have fallen.";
                var takers = balls.stream().filter(BallEvent::wicket)
                        .collect(Collectors.groupingBy(BallEvent::bowler, LinkedHashMap::new, Collectors.counting()));
                yield (int) result + " down. " + takers.entrySet().stream()
                        .map(e -> e.getKey() + " (" + e.getValue() + ")").collect(Collectors.joining(", ")) + ".";
            }
            case RUN_RATE -> "Run rate is " + rounded(result) + " per over.";
            case STRIKE_RATE -> "Strike rate: " + rounded(result) + " (" + sum(BallEvent::runs) + " off " + faced() + ").";
            case ECONOMY -> "Economy: " + rounded(result) + " per over.";
            case RUNS -> role == Role.BOWLER ? "Runs conceded: " + (int) result + "."
                    : individual ? (int) result + " runs off " + faced() + " balls."
                    : (int) result + " runs including extras.";
            default -> format(result) + " " + label(metric) + ".";
        };
    }

    private static double rounded(double value) {
        return Math.round(value * 100) / 100.0;
    }

    private static String format(double value) {
        return Math.rint(value) == value ? Integer.toString((int) value) : Double.toString(rounded(value));
    }

    private static String label(Metric metric) {
        return metric == Metric.DOTS ? "dot balls" : metric.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
    }
}

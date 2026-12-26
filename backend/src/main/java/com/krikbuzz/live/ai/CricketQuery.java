package com.krikbuzz.live.ai;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

/** The complete set of operations the model can request. No answer, SQL or expression fields. */
record CricketQuery(Metric metric, Operation operation, Role role, String player, String team,
                    Actor actor, Scope scope, long cycle, Innings innings, Window window,
                    int fromOver, int toOver, int count) {
    enum Metric {
        SCORE, RUNS, WICKETS, BALLS, DOTS, BOUNDARIES, FOURS, SIXES, SINGLES, DOUBLES, TRIPLES,
        EXTRAS, WIDES, NO_BALLS, BYES, LEG_BYES, STRIKE_RATE, ECONOMY, RUN_RATE,
        REQUIRED_RATE, TARGET, NEEDED, RESULT
    }
    enum Operation { TOTAL, LEADERS, FIRST, LAST, COMPARE }
    enum Role { BATTER, BOWLER }
    enum Actor { STRIKER, NON_STRIKER, CURRENT_BOWLER }
    enum Scope { CURRENT, PREVIOUS, NUMBERED }
    enum Innings { FIRST, SECOND, CURRENT, BOTH }
    enum Window { ALL, RANGE, POWERPLAY, LAST_OVER, CURRENT_OVER, LAST_N_OVERS }

    private static final Map<String, Object> OVER = Map.of("type", "INTEGER", "minimum", 1, "maximum", 20);
    private static final Map<String, Object> NAME = Map.of("type", "STRING");
    private static final Map<String, Object> FIELDS = Map.ofEntries(
            Map.entry("metric", choices(Metric.values())), Map.entry("operation", choices(Operation.values())),
            Map.entry("role", choices(Role.values())), Map.entry("player", NAME), Map.entry("team", NAME),
            Map.entry("actor", choices(Actor.values())), Map.entry("scope", choices(Scope.values())),
            Map.entry("cycle", Map.of("type", "INTEGER", "minimum", 1)),
            Map.entry("innings", choices(Innings.values())), Map.entry("window", choices(Window.values())),
            Map.entry("fromOver", OVER), Map.entry("toOver", OVER), Map.entry("count", OVER));

    static final Map<String, Object> SCHEMA = Map.of("type", "OBJECT", "required", List.of("metric"),
            "properties", FIELDS);

    private static Map<String, Object> choices(Enum<?>[] values) {
        return Map.of("type", "STRING", "enum", Arrays.stream(values).map(Enum::name).toList());
    }

    static CricketQuery parse(JsonNode node, String input) {
        require(node.isObject() && node.has("metric"));
        node.fieldNames().forEachRemaining(key -> require(FIELDS.containsKey(key)));
        Metric metric = option(node, "metric", Metric.class, null);
        Operation op = option(node, "operation", Operation.class, Operation.TOTAL);
        Actor actor = option(node, "actor", Actor.class, null);
        Role defaultRole = switch (metric) {
            case WICKETS, ECONOMY, DOTS -> Role.BOWLER;
            default -> Role.BATTER;
        };
        if (op == Operation.COMPARE) defaultRole = Role.BATTER;
        if (actor != null) defaultRole = actor == Actor.CURRENT_BOWLER ? Role.BOWLER : Role.BATTER;
        Role role = option(node, "role", Role.class, defaultRole);
        Scope scope = option(node, "scope", Scope.class, Scope.CURRENT);
        Innings innings = option(node, "innings", Innings.class, null);
        Window window = option(node, "window", Window.class, Window.ALL);
        long cycle = number(node, "cycle", Long.MAX_VALUE);
        int from = (int) number(node, "fromOver", 20);
        int to = (int) number(node, "toOver", 20);
        int count = (int) number(node, "count", 20);
        String player = mention(node, "player", input);
        String team = mention(node, "team", input);

        require((scope == Scope.NUMBERED) == (cycle > 0));
        require(window == Window.RANGE ? from > 0 && to >= from : from == 0 && to == 0);
        require((window == Window.LAST_N_OVERS) == (count > 0));
        if (actor != null) {
            require(player == null && scope == Scope.CURRENT && (innings == null || innings == Innings.CURRENT));
            require((actor == Actor.CURRENT_BOWLER) == (role == Role.BOWLER));
        }
        boolean individual = actor != null || player != null;
        if (op == Operation.LEADERS) require(!individual);
        if (op == Operation.COMPARE) {
            require(!individual && team == null && (innings == null || innings == Innings.BOTH));
            require(role == Role.BATTER && window != Window.CURRENT_OVER);
        }
        if (op == Operation.FIRST || op == Operation.LAST) {
            require(!EnumSet.of(Metric.SCORE, Metric.STRIKE_RATE, Metric.ECONOMY, Metric.RUN_RATE).contains(metric));
        }
        switch (metric) {
            case RESULT, TARGET, NEEDED, REQUIRED_RATE -> {
                require(!individual && op == Operation.TOTAL && window == Window.ALL && innings != Innings.BOTH);
                require(role == Role.BATTER);
            }
            case SCORE, RUN_RATE -> require(!individual && role == Role.BATTER && op != Operation.LEADERS);
            case STRIKE_RATE -> require(role == Role.BATTER);
            case ECONOMY -> require(role == Role.BOWLER);
            default -> { }
        }
        return new CricketQuery(metric, op, role, player, team, actor, scope, cycle, innings, window, from, to, count);
    }

    long cycleFor(long current) {
        return switch (scope) {
            case CURRENT -> current;
            case PREVIOUS -> current - 1;
            case NUMBERED -> cycle;
        };
    }

    private static long number(JsonNode node, String key, long max) {
        if (!node.has(key)) return 0;
        var value = node.get(key);
        require(value.isIntegralNumber() && value.canConvertToLong() && value.longValue() > 0 && value.longValue() <= max);
        return value.longValue();
    }

    private static String mention(JsonNode node, String key, String input) {
        if (!node.has(key)) return null;
        String value = node.get(key).textValue();
        require(value != null && !value.isBlank() && value.length() <= 60);
        require(!Names.normalize(value).isBlank());
        require((" " + Names.normalize(input) + " ").contains(" " + Names.normalize(value) + " "));
        return value;
    }

    private static <T extends Enum<T>> T option(JsonNode node, String key, Class<T> type, T fallback) {
        if (!node.has(key)) return fallback;
        require(node.get(key).isTextual());
        try {
            return Enum.valueOf(type, node.get(key).textValue());
        } catch (IllegalArgumentException invalid) {
            throw new AiProvider.Unavailable();
        }
    }

    private static void require(boolean valid) {
        if (!valid) throw new AiProvider.Unavailable();
    }
}

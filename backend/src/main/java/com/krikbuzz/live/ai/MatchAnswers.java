package com.krikbuzz.live.ai;

import com.krikbuzz.live.match.BallEvent;
import com.krikbuzz.live.match.MatchFacts.Game;
import com.krikbuzz.live.match.MatchFacts.Head;
import com.krikbuzz.live.match.MatchFacts.Player;
import com.krikbuzz.live.match.Scoreboard;

import java.util.List;

import static com.krikbuzz.live.ai.CricketQuery.*;

/** Resolve scope, participants and overs before aggregating. Only stored facts enter the answer. */
final class MatchAnswers {
    private MatchAnswers() {}

    private record Slice(String label, List<BallEvent> balls) {}

    static String answer(Head head, Game game, CricketQuery q) {
        if (game.cycle() < 1 || game.cycle() > head.cycle()
                || (game.balls().isEmpty() && game.cycle() != head.cycle())) return "Unavailable for that match.";
        String missing = "Unavailable for match " + game.cycle() + " at this point.";
        Scoreboard latest = game.balls().isEmpty() ? head.score() : game.balls().getLast().scoreboard();
        if (q.operation() == Operation.COMPARE) return compare(game, q, missing);

        String team = null;
        if (q.team() != null) {
            var teams = Names.resolve(q.team(), head.players().stream().map(Player::team).distinct().toList());
            if (teams.isEmpty()) return missing;
            if (teams.size() > 1) return "Please clarify which team you mean.";
            team = teams.getFirst();
        }
        String player = null;
        if (q.actor() != null) {
            if (latest.inningsComplete()) return missing;
            player = switch (q.actor()) {
                case STRIKER -> latest.striker().name();
                case NON_STRIKER -> latest.nonStriker().name();
                case CURRENT_BOWLER -> latest.bowler().name();
            };
        } else if (q.player() != null) {
            String selected = team;
            var players = Names.resolve(q.player(), head.players().stream()
                    .filter(p -> selected == null || selected.equals(p.team())).map(Player::name).toList());
            if (players.isEmpty()) return missing;
            if (players.size() > 1) return "Please clarify which player you mean: " + String.join(" or ", players) + "?";
            player = players.getFirst();
        } else if (q.metric() == Metric.STRIKE_RATE && q.operation() == Operation.TOTAL && team == null) {
            return "Please clarify which batter you mean. Give a name or specify the striker.";
        }
        if (player != null) {
            String selected = player;
            String side = head.players().stream().filter(p -> p.name().equals(selected))
                    .map(Player::team).findFirst().orElseThrow();
            if (team != null && !team.equals(side)) return missing;
            team = side;
        }
        int number = innings(q, latest, team);
        if (latest.innings() == 1 && latest.inningsComplete() && (team == null || team.equals(latest.bowlingTeam()))
                && q.innings() != Innings.FIRST && (q.metric() == Metric.TARGET || q.metric() == Metric.NEEDED)) {
            return "Match " + game.cycle() + " · Innings 1 complete — " + latest.bowlingTeam()
                    + " need " + (latest.runs() + 1) + " runs from 120 balls. The target is " + (latest.runs() + 1) + ".";
        }
        if (number > latest.innings()) return missing;
        if (number == 0 && (q.metric() == Metric.SCORE || q.metric() == Metric.RUN_RATE)) {
            return "Please clarify which innings you mean, or ask to compare both at the same stage.";
        }
        List<BallEvent> attempts = inning(game, number);
        if (attempts.isEmpty() && number != latest.innings()) return missing;
        var score = attempts.isEmpty() ? latest : attempts.getLast().scoreboard();
        if (team != null && !team.equals(side(score, q.role())) && q.metric() != Metric.RESULT) return missing;
        long seq = attempts.isEmpty() ? head.seq() : attempts.getLast().seq();
        String context = "Match " + game.cycle() + " · " + (number == 0 ? "Both innings" : "Innings " + number)
                + " · Ball #" + seq + " — ";

        switch (q.metric()) {
            case RESULT:
                return score.result() == null ? missing : "Match " + game.cycle() + " · Final — " + score.result();
            case TARGET:
                if (score.target() != null) return context + "The target is " + score.target() + ".";
                return !score.inningsComplete() ? missing : context + "The target is " + (score.runs() + 1) + ".";
            case REQUIRED_RATE:
                return score.requiredRunRate() == null ? missing :
                        context + "Required run rate is " + score.requiredRunRate() + " per over.";
            case NEEDED:
                if (score.target() == null || score.inningsComplete()) return missing;
                return context + score.battingTeam() + " need " + (score.target() - score.runs()) + " runs from "
                        + (120 - score.legalBalls()) + " balls.";
            case SCORE:
                if (q.window() == Window.ALL) return context + score.battingTeam() + " are "
                        + score.runs() + "/" + score.wickets() + " after " + score.overs() + " overs.";
                break;
            default:
                break;
        }

        var slice = number == 0 ? combined(game, q) : slice(attempts, q);
        if (slice == null) return missing;
        String selected = player;
        var rows = selected == null ? slice.balls() : slice.balls().stream()
                .filter(b -> selected.equals(q.role() == Role.BOWLER ? b.bowler() : b.batter())).toList();
        if (rows.isEmpty() && (player != null || q.operation() != Operation.TOTAL)) return missing;
        Figures figures = new Figures(rows, q.role(), player != null);
        String fact = switch (q.operation()) {
            case TOTAL -> figures.total(q.metric());
            case LEADERS -> figures.leaders(q.metric());
            case FIRST, LAST -> figures.occurrence(q.metric(), q.operation());
            case COMPARE -> throw new IllegalStateException("Comparison already handled");
        };
        if (fact == null) return missing;
        String who = player != null ? player : team;
        return context + (who == null ? "" : who + " · ") + slice.label() + fact;
    }

    private static String side(Scoreboard s, Role role) {
        return role == Role.BOWLER ? s.bowlingTeam() : s.battingTeam();
    }

    private static int innings(CricketQuery q, Scoreboard latest, String team) {
        if (q.innings() == null) {
            if (team == null || q.metric() == Metric.RESULT || team.equals(side(latest, q.role()))) return latest.innings();
            return 3 - latest.innings();
        }
        return switch (q.innings()) {
            case FIRST -> 1;
            case SECOND -> 2;
            case CURRENT -> latest.innings();
            case BOTH -> team == null ? 0 : team.equals(side(latest, q.role())) ? latest.innings() : 3 - latest.innings();
        };
    }

    private static List<BallEvent> inning(Game game, int number) {
        return game.balls().stream().filter(b -> number == 0 || b.innings() == number).toList();
    }

    private static Slice combined(Game game, CricketQuery q) {
        if (q.window() == Window.ALL) return new Slice("", game.balls());
        var first = slice(inning(game, 1), q);
        var second = slice(inning(game, 2), q);
        if (first == null || second == null) return null;
        var both = new java.util.ArrayList<>(first.balls());
        both.addAll(second.balls());
        return new Slice("First: " + first.label() + "Second: " + second.label(), both);
    }

    private static Slice slice(List<BallEvent> attempts, CricketQuery q) {
        if (q.window() == Window.ALL) return new Slice("", attempts);
        if (attempts.isEmpty()) return null;
        var last = attempts.getLast();
        int completed = last.scoreboard().legalBalls() / 6;
        int start;
        int end;
        switch (q.window()) {
            case LAST_OVER -> start = end = completed;
            case LAST_N_OVERS -> {
                start = completed - q.count() + 1;
                end = completed;
            }
            case POWERPLAY -> {
                start = 1;
                end = Math.min(last.over(), 6);
            }
            case CURRENT_OVER -> start = end = last.over();
            case RANGE -> {
                start = q.fromOver();
                end = q.toOver();
            }
            default -> throw new IllegalStateException("Unknown window");
        }
        if (start < 1 || end > last.over()) return null;
        String label = start == end ? "Over " + start : "Overs " + start + "–" + end;
        if (q.window() == Window.POWERPLAY) label = "Powerplay · " + label;
        if (end > completed) label += last.scoreboard().inningsComplete() ? " (partial)" : " (so far)";
        var rows = attempts.stream().filter(b -> b.over() >= start && b.over() <= end).toList();
        return new Slice(label + " · ", rows);
    }

    private static String compare(Game game, CricketQuery q, String missing) {
        var first = inning(game, 1);
        var second = inning(game, 2);
        if (first.isEmpty() || second.isEmpty()) return missing;
        int n = Math.min(first.getLast().scoreboard().legalBalls(), second.getLast().scoreboard().legalBalls());
        if (q.window() == Window.RANGE) {
            if (q.toOver() * 6 > n) return missing;
            n = q.toOver() * 6;
        }
        if (q.window() == Window.POWERPLAY) n = Math.min(n, 36);
        if (n == 0) return missing;
        var a = slice(through(first, n), q);
        var b = slice(through(second, n), q);
        if (a == null || b == null) return missing;
        String left = new Figures(a.balls(), Role.BATTER, false).total(q.metric());
        String right = new Figures(b.balls(), Role.BATTER, false).total(q.metric());
        if (left == null || right == null) return missing;
        return "Match " + game.cycle() + " · " + a.label() + "At " + n / 6 + "." + n % 6 + " overs — "
                + first.getFirst().scoreboard().battingTeam() + " " + left + " · "
                + second.getFirst().scoreboard().battingTeam() + " " + right;
    }

    // Cut at the nth legal delivery. Do not count trailing wides or no-balls from the next stage.
    private static List<BallEvent> through(List<BallEvent> balls, int n) {
        int index = 0;
        while (n > 0) {
            if (balls.get(index++).legalDelivery()) n--;
        }
        return balls.subList(0, index);
    }
}

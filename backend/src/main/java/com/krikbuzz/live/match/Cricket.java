package com.krikbuzz.live.match;

import com.krikbuzz.live.match.Scoreboard.Batter;
import com.krikbuzz.live.match.Scoreboard.Bowler;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Pure T20 rules. Roster indices are zero-based and only used inside the scoring aggregate. */
final class Cricket {
    private static final int LIMIT = 120;

    private static boolean finished(int wickets, int balls, int runs, Integer target) {
        return wickets == 10 || balls == LIMIT || (target != null && runs >= target);
    }

    record Innings(UUID id, int number, String battingTeam, String bowlingTeam, Integer target,
                   int runs, int wickets, int extras, int legalBalls, int strikerIndex,
                   int nonStrikerIndex, int bowlerIndex, boolean freeHit) {
        boolean complete() {
            return finished(wickets, legalBalls, runs, target);
        }

        String result() {
            if (target == null || !complete()) return null;
            if (runs == target - 1) return "Tie";
            if (runs >= target) return battingTeam + " won by " + margin(10 - wickets, "wicket");
            return bowlingTeam + " won by " + margin(target - 1 - runs, "run");
        }

        private String margin(int count, String unit) {
            return count + " " + unit + (count == 1 ? "" : "s");
        }

        int over() { return legalBalls / 6 + 1; }
        int ball() { return legalBalls % 6 + 1; }
    }

    record Card(Innings innings, List<Batter> batting, List<Bowler> bowling) {
        Card {
            batting = List.copyOf(batting);
            bowling = List.copyOf(bowling);
        }

        Scoreboard snapshot() {
            var i = innings;
            int balls = i.legalBalls();
            Double required = i.target() == null || i.complete() ? null
                    : rate(i.target() - i.runs(), LIMIT - balls);
            return new Scoreboard(i.id(), i.number(), i.battingTeam(), i.bowlingTeam(),
                    i.runs(), i.wickets(), balls, balls / 6 + "." + balls % 6, i.extras(),
                    rate(i.runs(), balls), i.target(), required,
                    i.strikerIndex() < 0 ? null : batting.get(i.strikerIndex()),
                    batting.get(i.nonStrikerIndex()), bowling.get(i.bowlerIndex()),
                    i.freeHit(), i.complete(), i.result());
        }
    }

    static double rate(int runs, int balls) {
        return balls == 0 ? 0 : Math.round(runs * 600.0 / balls) / 100.0;
    }

    record Delivery(Outcome outcome, Card after) {}

    private static Outcome resolve(Innings i, Outcome outcome) {
        // Running stops when the target is reached. Boundaries receive the full allowance.
        if (i.target() != null && (outcome == Outcome.DOUBLE || outcome == Outcome.TRIPLE)) {
            int needed = i.target() - i.runs();
            if (needed < outcome.runs) outcome = needed == 1 ? Outcome.SINGLE : Outcome.DOUBLE;
        }
        return outcome;
    }

    static Delivery play(Card card, Outcome attempt) {
        var i = card.innings();
        if (i.complete()) throw new IllegalStateException("Innings already finished");
        Outcome outcome = resolve(i, attempt);
        if (i.freeHit() && outcome.wicket()) throw new IllegalArgumentException("Bowled on a free hit");

        int striker = i.strikerIndex();
        int partner = i.nonStrikerIndex();
        int bowler = i.bowlerIndex();
        var batting = new ArrayList<>(card.batting());
        var bowling = new ArrayList<>(card.bowling());
        batting.set(striker, batting.get(striker).face(outcome));
        bowling.set(bowler, bowling.get(bowler).bowl(outcome));

        int balls = i.legalBalls() + (outcome.legal() ? 1 : 0);
        int wickets = i.wickets() + (outcome.wicket() ? 1 : 0);
        int runs = i.runs() + outcome.total();
        boolean done = finished(wickets, balls, runs, i.target());
        if (outcome.wicket()) striker = done ? -1 : wickets + 1;
        boolean crossed = outcome.legal() && outcome.total() % 2 == 1;
        boolean overEnd = outcome.legal() && balls % 6 == 0;
        if (!done && crossed != overEnd) {
            int previous = striker;
            striker = partner;
            partner = previous;
        }
        boolean freeHit = !done && (outcome == Outcome.NO_BALL || (i.freeHit() && !outcome.legal()));
        var next = new Innings(i.id(), i.number(), i.battingTeam(), i.bowlingTeam(), i.target(),
                runs, wickets, i.extras() + outcome.extras, balls, striker, partner,
                overEnd && !done ? (bowler + 1) % bowling.size() : bowler, freeHit);
        return new Delivery(outcome, new Card(next, batting, bowling));
    }
}

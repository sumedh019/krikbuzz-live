package com.krikbuzz.live.match;

import java.util.UUID;

public record Scoreboard(UUID inningsId, int innings, String battingTeam, String bowlingTeam,
                         int runs, int wickets, int legalBalls, String overs, int extras,
                         double runRate, Integer target, Double requiredRunRate,
                         Batter striker, Batter nonStriker, Bowler bowler, boolean freeHit,
                         boolean inningsComplete, String result) {

    public record Batter(int id, String name, int runs, int balls, int fours, int sixes, boolean dismissed) {
        Batter face(Outcome outcome) {
            return new Batter(id, name, runs + outcome.runs, balls + (outcome == Outcome.WIDE ? 0 : 1),
                    fours + (outcome == Outcome.FOUR ? 1 : 0), sixes + (outcome == Outcome.SIX ? 1 : 0),
                    outcome.wicket());
        }
    }

    public record Bowler(int id, String name, int legalBalls, int runs, int wickets) {
        Bowler bowl(Outcome outcome) {
            int conceded = outcome == Outcome.BYE || outcome == Outcome.LEG_BYE ? 0 : outcome.total();
            return new Bowler(id, name, legalBalls + (outcome.legal() ? 1 : 0),
                    runs + conceded, wickets + (outcome.wicket() ? 1 : 0));
        }
    }
}

package com.krikbuzz.live.match;

public enum Outcome {
    DOT(0, 0), SINGLE(1, 0), DOUBLE(2, 0), TRIPLE(3, 0), FOUR(4, 0), SIX(6, 0),
    BOWLED(0, 0), WIDE(0, 1), NO_BALL(0, 1), BYE(0, 1), LEG_BYE(0, 1);

    final int runs;
    final int extras;

    Outcome(int runs, int extras) {
        this.runs = runs;
        this.extras = extras;
    }

    boolean legal() { return this != WIDE && this != NO_BALL; }
    boolean wicket() { return this == BOWLED; }
    int total() { return runs + extras; }
}

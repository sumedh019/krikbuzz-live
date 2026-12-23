package com.krikbuzz.live.match;

@FunctionalInterface
public interface OutcomeSource {
    Outcome next(boolean freeHit);
}

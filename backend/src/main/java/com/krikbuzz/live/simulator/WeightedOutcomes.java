package com.krikbuzz.live.simulator;

import com.krikbuzz.live.match.Outcome;
import com.krikbuzz.live.match.OutcomeSource;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

@Component
class WeightedOutcomes implements OutcomeSource {
    @Override
    public Outcome next(boolean freeHit) {
        return draw(ThreadLocalRandom.current(), freeHit);
    }

    static Outcome draw(RandomGenerator random, boolean freeHit) {
        int roll = random.nextInt(1000);
        if (roll < 325) return Outcome.DOT;
        if (roll < 665) return Outcome.SINGLE;
        if (roll < 745) return Outcome.DOUBLE;
        if (roll < 750) return Outcome.TRIPLE;
        if (roll < 855) return Outcome.FOUR;
        if (roll < 910) return Outcome.SIX;
        if (roll < 950) return freeHit ? Outcome.SIX : Outcome.BOWLED;
        if (roll < 975) return Outcome.WIDE;
        if (roll < 985) return Outcome.NO_BALL;
        if (roll < 990) return Outcome.BYE;
        return Outcome.LEG_BYE;
    }
}

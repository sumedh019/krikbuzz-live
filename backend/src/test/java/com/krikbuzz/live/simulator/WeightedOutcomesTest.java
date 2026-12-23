package com.krikbuzz.live.simulator;

import com.krikbuzz.live.match.Outcome;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class WeightedOutcomesTest {
    @Test
    void seededDrawsCoverTheRuleSetAndProtectFreeHits() {
        var ordinary = new Random(23);
        var protectedBalls = new Random(23);
        var seen = EnumSet.noneOf(Outcome.class);
        for (int n = 0; n < 5000; n++) {
            Outcome outcome = WeightedOutcomes.draw(ordinary, false);
            Outcome freeHit = WeightedOutcomes.draw(protectedBalls, true);
            seen.add(outcome);
            assertThat(freeHit).isNotEqualTo(Outcome.BOWLED);
            if (outcome != Outcome.BOWLED) assertThat(freeHit).isEqualTo(outcome);
        }
        assertThat(seen).containsExactlyInAnyOrder(Outcome.values());
    }
}

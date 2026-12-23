package com.krikbuzz.live.simulator;

import com.krikbuzz.live.match.MatchService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "simulation.enabled", havingValue = "true", matchIfMissing = true)
class DemoSimulator {
    private final MatchService matches;

    DemoSimulator(MatchService matches) {
        this.matches = matches;
    }

    // Poll frequently enough to avoid losing an entire tick to scheduler jitter on another node.
    @Scheduled(fixedRate = 100)
    void tick() {
        matches.advance("demo", true);
    }
}

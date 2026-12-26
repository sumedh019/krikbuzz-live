package com.krikbuzz.live.match;

import com.krikbuzz.live.prediction.PredictionSettlement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

@Service
public class MatchService {
    private static final Logger log = LoggerFactory.getLogger(MatchService.class);
    private final MatchStore store;
    private final OutcomeSource outcomes;
    private final BallDispatcher dispatcher;
    private final TransactionTemplate write;
    private final long interval;
    private final PredictionSettlement settlement;

    MatchService(MatchStore store, OutcomeSource outcomes, BallDispatcher dispatcher,
                 PredictionSettlement settlement, PlatformTransactionManager transactions,
                 @Value("${simulation.interval-ms}") long interval) {
        if (interval <= 0) throw new IllegalArgumentException("Simulation interval must be positive");
        this.store = store;
        this.outcomes = outcomes;
        this.dispatcher = dispatcher;
        this.settlement = settlement;
        this.write = new TransactionTemplate(transactions);
        this.interval = interval;
    }

    record MatchView(String id, boolean simulated, long seq, long matchCycleId, Scoreboard scoreboard) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<MatchView> matches() {
        return store.matches().stream().map(match -> new MatchView(match.id(), true, match.lastSeq(),
                match.cycleId(), store.card(store.current(match)).snapshot())).toList();
    }

    @Transactional(propagation = Propagation.NEVER)
    public void replay(String id, long since, Consumer<String> emit) {
        store.replay(id, since, emit);
    }

    // Refuse an outer transaction so the scoring commit always precedes the dispatch transaction.
    @Transactional(propagation = Propagation.NEVER)
    public BallEvent advance(String id, boolean scheduled) {
        BallEvent event = write.execute(status -> generate(id, scheduled));
        if (event != null) {
            try {
                dispatcher.through(id, event.seq());
            } catch (RuntimeException failure) {
                log.error("Dispatch failed for {} at {}. Next commit will retry", id, event.seq(), failure);
            }
        }
        return event;
    }

    private BallEvent generate(String id, boolean scheduled) {
        var match = store.lock(id);
        Instant now = store.databaseTime();
        Instant due = match.nextDueAt().toInstant();
        if (scheduled && now.isBefore(due)) return null;

        long cycle = match.cycleId();
        var i = store.current(match);
        if (i.complete()) {
            if (i.number() == 1) {
                i = store.start(match, cycle, i.runs() + 1);
            } else {
                cycle = Math.incrementExact(cycle);
                i = store.start(match, cycle, null);
            }
        }
        var card = store.card(i);
        var delivery = Cricket.play(card, outcomes.next(i.freeHit()));
        var outcome = delivery.outcome();
        var after = delivery.after();
        var event = new BallEvent("ball", id, Math.incrementExact(match.lastSeq()), cycle, i.id(),
                i.number(), i.over(), i.ball(), outcome.legal(), i.freeHit(),
                card.batting().get(i.strikerIndex()).name(), card.bowling().get(i.bowlerIndex()).name(),
                outcome, outcome.runs, outcome.extras, outcome.wicket(), now, after.snapshot());
        store.save(event, after, i, scheduled ? now.plusMillis(interval) : due);
        settlement.finish(event);
        return event;
    }
}

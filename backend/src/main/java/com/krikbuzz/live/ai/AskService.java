package com.krikbuzz.live.ai;

import com.krikbuzz.live.match.MatchFacts;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;

@Service
class AskService {
    static final String REFUSAL = "I can only answer supported questions about this simulated match.";
    private final MatchFacts facts;
    private final AiProvider provider;
    private final AiBudget budget;
    private final JdbcTemplate db;
    private final Semaphore capacity = new Semaphore(4);

    AskService(MatchFacts facts, AiProvider provider, AiBudget budget, JdbcTemplate db) {
        this.facts = facts;
        this.provider = provider;
        this.budget = budget;
        this.db = db;
    }

    static class RateLimited extends RuntimeException {}

    String ask(String id, UUID user, String input) {
        if (db.update("""
                INSERT INTO krikbuzz.ask_limits AS l VALUES (?,clock_timestamp()+interval '3 seconds')
                ON CONFLICT (user_id) DO UPDATE SET next_at=excluded.next_at
                WHERE l.next_at <= clock_timestamp()
                """, user) == 0) throw new RateLimited();
        var head = facts.capture(id);
        if (Question.unsafe(input)) return REFUSAL;
        if (!capacity.tryAcquire()) throw new AiProvider.Unavailable();
        try {
            if (provider.unavailable()) throw new AiProvider.Unavailable();
            budget.ask();
            Question plan = Question.interpret(provider, input.strip());
            if (plan.status() == Question.Status.UNSUPPORTED) return REFUSAL;
            if (plan.status() == Question.Status.CLARIFY) {
                return "Please clarify the statistic, player, team or innings you mean.";
            }
            var games = new HashMap<Long, MatchFacts.Game>();
            return plan.queries().stream().map(q -> {
                var game = games.computeIfAbsent(q.cycleFor(head.cycle()), cycle -> facts.read(head, cycle));
                return MatchAnswers.answer(head, game, q);
            }).collect(Collectors.joining("\n"));
        } catch (AiProvider.Blocked blocked) {
            return REFUSAL;
        } finally {
            capacity.release();
        }
    }
}

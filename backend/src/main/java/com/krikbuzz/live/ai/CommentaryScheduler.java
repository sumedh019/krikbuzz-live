package com.krikbuzz.live.ai;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "commentary.enabled", matchIfMissing = true)
class CommentaryScheduler {
    private static final Logger logger = LoggerFactory.getLogger(CommentaryScheduler.class);
    private static final int SLOTS = 5;
    private final ScheduledExecutorService pool = Executors.newScheduledThreadPool(SLOTS,
            Thread.ofPlatform().daemon().name("commentary-", 0).factory());
    private final CommentaryWorker worker;

    CommentaryScheduler(CommentaryWorker worker) {
        this.worker = worker;
    }

    @PostConstruct
    void start() {
        // A fixed number of recurring tasks. Never enqueue a runnable per delivery.
        for (int i = 0; i < SLOTS; i++) {
            pool.scheduleWithFixedDelay(this::tick, i * 100L, 500, TimeUnit.MILLISECONDS);
        }
    }

    private void tick() {
        try {
            worker.processOne();
        } catch (RuntimeException failure) {
            logger.warn("Commentary worker interrupted ({})", failure.getClass().getSimpleName());
        }
    }

    @PreDestroy
    void stop() {
        pool.shutdownNow();
    }
}

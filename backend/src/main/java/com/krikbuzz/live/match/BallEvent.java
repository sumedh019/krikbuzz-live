package com.krikbuzz.live.match;

import java.time.Instant;
import java.util.UUID;

public record BallEvent(String type, String matchId, long seq, long matchCycleId, UUID inningsId,
                        int innings, int over, int ball, boolean legalDelivery, boolean freeHit,
                        String batter, String bowler, Outcome outcome, int runs, int extras,
                        boolean wicket, Instant timestamp, Scoreboard scoreboard) {}

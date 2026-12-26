# One-week roadmap

The day allocations are targets. Advance after the acceptance checks for the current phase pass. The API contract in AGENTS.md applies throughout.

| Phase | Target | Acceptance criteria |
| --- | --- | --- |
| 1. Foundation | Day 1 | Compose services become healthy. Flyway initializes a fresh database. The Maven build and health test pass. GET /api/health returns exactly {"status":"ok"}. A clean npm install from the lockfile, tests and production build succeed. The mobile landing page detects connection failure and recovery. |
| 2. Identity | Day 2 | Signup and login return token and safe user data. Passwords are BCrypt hashes. Duplicate email races are handled. Invalid or expired tokens yield 401 on protected routes. Fans receive 403 on admin operations. Public health remains accessible. Verify migrations and access control with PostgreSQL Testcontainers and MockMvc. |
| 3. Match engine | Day 3 | Seed demo, expose matches, ordered ball history and admin-only simulation. Observe deliveries at most three seconds apart through repeated resets. Test extras, legal balls, wickets, overs and run rate. Verify sequence monotonicity after restart and simultaneous writers. |
| 4. Live scoreboard | Day 4 | Native WebSocket clients receive committed balls within one second. Forced reconnects during writes reproduce database order without gaps or duplicates. The responsive scoreboard handles initial load, empty matches, errors and reconnects. |
| 5. Predictions | Day 5 | Enforce one submission per user per over under races. Reject submissions once the over starts. Verify every pair of buckets against 10/3/0 scoring. Repeated settlement leaves points unchanged. Connected clients see updated rankings. |
| 6. Fan chat | Day 6 | The sixth message in a rolling ten-second window is rate-limited. Abusive text returns 422 and is never broadcast. Accepted messages reach subscribers. |
| 7. Commentary and Ask the Match | Day 7 | Commentary uses only ball data. Q&A answers from stored facts and refuses unsupported questions. Simulated Gemini failures do not delay deliveries or broadcasts. |
| Release checks | Day 7 | Run backend, frontend and integration suites from a clean checkout. Record concurrency, latency and replay with the Node WebSocket harness. Exercise slow clients, restart, keyboard navigation, mobile layouts and failure states. Review secret handling and setup docs before handoff. |

## Phase 2 progress

Implemented fan registration, login, BCrypt, JWT verification, database-backed roles, optional administrator bootstrap and the in-memory React session. PostgreSQL Testcontainers exercises migrations, registration races and persistence. MockMvc covers the public and protected routes, including test-only handlers for future actions.

## Phase 3 progress

Implemented the fictional India versus Australia T20, transactional scoring, continuous scheduling, administrator simulation, persistent cycle and innings history, ordered REST replay, post-commit application events and the temporary polling scoreboard. Tests cover score reconciliation, innings boundaries, rollback, contention, restart, replay and API permissions. The public match ID remains demo.

## Phase 4 progress

Implemented native read-only WebSockets, ordered database replay, bounded per-viewer queues, heartbeat cleanup and dashboard reconnects. Tests exercise rollback, missed notifications, overlapping replay, restart, duplicate publication, concurrent simulation, disconnected clients and slow consumers. The [single-host load check](../README.md#reproduce-the-local-latency-and-replay-checks) verifies 50 simultaneous viewers across 20 live deliveries, then disconnects and resumes all 50. Revalidate latency in the eventual hosting environment. Redis fan-out remains a later enhancement.

## Phase 5 progress

Implemented authenticated, immutable predictions for the next unstarted over and advance opening overs, including the next match cycle. A shared match lock coordinates submission with the first attempt. Over completion settles pending picks once, with partial or unplayed overs voided at innings end. Public cumulative standings refresh via independent WebSocket notifications. PostgreSQL tests cover lock races in both orders, scoring boundaries, retries, restart, rollback, rollover and privacy. Browser tests cover submission, conflict handling, reconnect and live updates.

## Phase 6 progress (M5)

Implemented persistent public match history, JWT-authenticated submission, five attempts per rolling ten seconds, Gemini moderation, committed chat broadcasting and reconnect recovery. Tests cover concurrent attempts, provider failures, rollback, independent WebSocket identifiers, UI feedback and duplicate suppression. The default installation permits viewing without a Gemini key and fails closed on submission. Verify the selected Gemini model with credentials before release.

## Phase 7 progress (M6)

V7 adds persistent commentary, restart recovery, request budgets and per-account question throttling. The dashboard upgrades factual fallback lines as constrained Gemini compositions arrive, restores the visible feed after reconnect and supports authenticated questions about current and past simulated games. Gemini translates free-form wording into up to three validated queries. The server filters stored deliveries by innings, over range and player or team, calculates the requested statistics and asks for clarification on ambiguous names. A frozen sequence keeps each answer consistent while the simulation continues.

The automated suite uses mocked providers. Before release, confirm both new tasks with genuine Gemini credentials, review the model's accepted composition rate and allocate adequate quota for the chosen coverage. The default allowance does not cover 24-hour AI generation. Verify public latency separately.

## Phase 8 production readiness

The single-host stack adds multi-stage images, same-origin TLS and WSS, private persistent PostgreSQL, readiness checks and structured logs. V8 backfills transactional standings. History reads release connections between bounded pages. Release checks cover the disposable production stack, restart, mobile accessibility and 50 concurrent viewers. Follow the [operations guide](PRODUCTION.md) for backup, upgrade and release checks. Public hosting and genuine provider testing remain separate acceptance steps.

## Later enhancements

Validate Redis Pub/Sub with multiple application instances and message loss. Add grounded innings summaries, offline PWA support, opt-in wicket notifications and voice Q&A after the core assignment.

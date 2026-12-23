# Architecture

## Running in Phase 3

The browser requests the React app from Vite on port 5173. Vite proxies relative /api requests to Spring Boot on port 8080. This keeps development requests same-origin. A future production host should route /api and WebSocket upgrades on /ws to the application.

The public health controller returns a fixed liveness response. The UI checks it on mount, every 15 seconds and on manual retry, with a five-second timeout. A successful check confirms HTTP reachability only. After startup a database outage would require a separate readiness check.

Spring Boot connects to PostgreSQL over JDBC. Flyway records migration history in public and V1 creates the krikbuzz schema. Hibernate validates mappings and uses that schema by default. Future migrations should explicitly qualify table names. Compose persists PostgreSQL in a named volume and binds both services to loopback. Redis is provisioned for later work and has no application client yet.

## Authentication and authorization

V2 creates krikbuzz.users with a UUID primary key, normalized unique email, display name, BCrypt hash, constrained FAN or ADMIN role and timestamp with time zone. Hibernate validates the mapping. Registration uses a single transactional PostgreSQL insert with ON CONFLICT (email) DO NOTHING. The unique index serializes competing registrations. Only the successful insert receives a token. A duplicate returns 409 without exposing SQL details.

1. JSON request DTOs trim names and normalize email with locale-independent lowercase. Validation runs before hashing. Passwords retain whitespace and must fit BCrypt's 72-byte UTF-8 limit. The server fixes the public role to FAN.
2. Signup hashes with BCrypt cost 12. Login checks the stored hash or performs a dummy check for an unknown email. Both credential failures return the same 401. Responses contain an explicit safe profile and a signed token. Sensitive DTO string representations are redacted.
3. Spring Security and Nimbus sign HS256 tokens with a dedicated environment key. Generate at least 32 random bytes and encode them as Base64. Startup rejects missing, malformed, short or obviously repetitive keys. Use the same key and synchronized clocks across instances. Rotation invalidates existing tokens.
4. The resource server verifies the signature and checks issuer, audience, UUID subject, issue time, expiry and configured lifetime before loading the current role from PostgreSQL. A deleted user loses access immediately. Each authenticated request incurs an indexed database lookup. The server ignores client-supplied roles.
5. The filter chain permits public GET health, matches, balls, leaderboard and /ws as well as POST signup and login. Predictions, chat and ask require a verified identity. Simulation requires ADMIN. Other routes are denied by default. Missing or invalid authentication returns 401. Authenticated denials return 403. The matches list, ball history and administrator simulation routes are implemented. Other planned routes have test-only handlers.
6. Administrator provisioning runs at startup only when configured. It reuses signup validation and the unique insert. Existing administrators are preserved and a collision with a fan stops startup. Remove bootstrap credentials once the administrator exists.

The application authenticates only through explicitly supplied Bearer headers. Sessions, request caching and form-based login are unused. CSRF protection is disabled for this header-only API. Revisit it before introducing cookie authentication. Require TLS and avoid logging authorization headers and bodies. The browser keeps the token in React state only. A refresh or logout clears that state. There are no refresh tokens or per-token revocation records. Before public exposure, plan login throttling and key rotation procedures.

## Module boundaries

One Spring Boot process owns HTTP, socket sessions and background work. Create packages as features land.

| Package | Responsibility |
| --- | --- |
| auth | Credentials, token issuance and verified identity |
| match | Delivery history, scoring rules, match state and statistics |
| simulator | Scheduled and admin-triggered progression via the same match service |
| websocket | Native session lifecycle, replay, ordered writes and slow clients |
| prediction | Over eligibility, settlement and leaderboard |
| chat | Rate limits, moderation decisions and publication |
| ai | Provider boundary, Gemini adapter, commentary and grounded answers |
| config | Security policy, origins, executors and external settings |
| common | Health and shared HTTP error mapping |

Controllers translate validated DTOs to service calls. Services own transactions. Repositories keep persistence details private. Authenticate protected HTTP calls with Bearer JWTs, hash passwords with BCrypt and enforce roles server-side. Keep signup fan-only. Validate socket origins and authorize private operations before subscription.

## Scoring and state

The simulation is a fictional T20 between India and Australia. India always bats first. There is no real international fixture or external feed. V3 adds the following tables to krikbuzz and V4 seeds the teams, 22 players, demo, initial innings, 20 empty overs and publication cursor.

| Table | Ownership and invariant |
| --- | --- |
| teams, players | Team name is the key. Player IDs are stable and the 11 batting positions are unique per team. Positions 7–11 bowl in order. |
| matches | One public ID, two teams, current BIGINT cycle number, last committed BIGINT sequence and next automatic deadline. A game is identified by (match ID, cycle number). |
| innings | A fresh UUID per innings and a unique (match ID, cycle number, innings number). Carries target, totals, free hit and zero-based lineup indices. The highest innings number in the current cycle is active. |
| batting_stats, bowling_stats | Keyed by innings UUID and player ID. Only the batter and bowler involved in the attempt need writes. Missing rows represent zero figures. |
| overs | Keyed by innings UUID and one-based over number. Tracks attempts, legal deliveries, total runs including extras, and generated started/completed flags. |
| deliveries | Indexed primary key (match_id, seq). Foreign keys identify the innings and over, batter and bowler. Columns capture outcome, runs, extras, wicket, legality, free hit and UTC instant. The JSONB event freezes the scoreboard immediately after the attempt. |
| delivery_dispatch | One cursor per public match serializes application event publication across competing writers. |

The match repository uses Spring JDBC inside Spring-managed transactions for explicit PostgreSQL locks, upserts and cursor reads. The existing authentication module continues to use JPA. All state is derived from committed PostgreSQL records. Each scoring step loads only the active innings and its fixed-size lineup. API reads of the scoreboard use repeatable read so the sequence and player figures are consistent.

### Rules

The pure Cricket service handles state transitions. The production outcome source draws independent weighted attempts. Tests can supply scripted outcomes or a seeded generator.

| Outcome | Weight | Effect |
| --- | ---: | --- |
| DOT | 32.5% | Legal ball, no runs |
| SINGLE, DOUBLE, TRIPLE | 34%, 8%, 0.5% | Bat runs. Stop running once the chase succeeds. |
| FOUR, SIX | 10.5%, 5.5% | Full boundary allowance to batter and team |
| BOWLED | 4% | Legal wicket credited to the bowler. A free hit maps this draw to a six. |
| WIDE | 2.5% | One extra, no legal ball or ball faced |
| NO_BALL | 1% | One extra and one ball faced, no legal ball. The next legal delivery is a free hit, including after intervening wides or further no-balls. |
| BYE, LEG_BYE | 0.5%, 1% | One extra, a legal ball and a ball faced. No charge to the bowler. |

Only bowled dismissals are modeled. No run-outs, catches, multiple extras on one ball, combined no-ball and bat runs, penalties, rain adjustments, super overs or lineup changes. Team runs are the sum of batting runs and extras. Bowling figures include bat runs, wides and no-balls. Odd completed runs swap the ends. Each sixth legal ball swaps ends again and rotates the bowler, with five bowlers limited to four overs each. A wicket brings in the next unused batter if play continues.

Display overs as integer quotient and remainder by six. Current run rate is runs × 6 / legal balls, zero before a legal ball. During the chase, required rate is remaining runs × 6 / remaining legal balls. Rates are rounded to two decimal places. Either 120 legal deliveries or ten wickets ends an innings. The second innings also ends upon reaching the first score plus one. A level finish is a tie. The terminal snapshot and result remain visible until the next attempt. That attempt starts the chase or increments the cycle and starts a fresh first innings. Neither operation discards historical rows or resets the public sequence.

### Concurrency and replay

1. Spring checks the demo every 100 ms while enabled. Each writer locks the matching row with SELECT FOR UPDATE, then reads the PostgreSQL clock. Scheduled calls skip if the persisted deadline is still in the future. Otherwise they advance it by the configured interval from the current time. Manual calls always generate one delivery and leave the scheduled deadline unchanged. Scheduling resolution and database latency affect actual spacing.
2. MatchService allocates last_seq + 1 while holding the lock. It advances innings, player and over statistics and inserts the delivery in the same transaction. Rollback restores the counter, deadline and all figures. The next writer can reuse the number. The service rejects an enclosing transaction so a caller cannot defer the commit past publication.
3. After commit, a separate transaction locks delivery_dispatch and walks the persisted log from published_seq + 1 through the writer's sequence. If a later writer gets there first, it publishes predecessors in order. Spring listeners receive immutable BallEvent records. On failure the cursor rolls back and the next write retries. Consumers must deduplicate by match and sequence because crashes or listener failures can repeat notifications. A final pending event waits for the next successful write. Keep synchronous listeners short.
4. REST replay reads the JSONB event using a single ordered query after an exclusive nonnegative signed BIGINT cursor. The server fetches 128 rows at a time and streams one JSON array without limiting the result. New commits after the query snapshot are picked up by the next request. The browser bootstraps from the latest scoreboard and at most 24 recent events, ignores duplicates and retries gaps from its last good cursor. It displays only current-innings events. REST polling is temporary.

### Future integration and limitations

- Prediction locking can take the same match lock and use (innings UUID, over number). All 20 rows start with zero attempts. Even a wide or no-ball sets started on the first attempt. Completed requires six legal balls. A terminal partial over remains started and incomplete with its actual runs. The innings completion flag distinguishes it from a live over. A new innings is currently created during its first attempt, so a future first-over prediction window needs earlier initialization.
- A future native WebSocket hub can use BallEvent and the committed log for catch-up. Register a buffering subscriber before reading a high-water mark. Replay through that mark and drain live events in order, filling gaps from PostgreSQL. Use bounded queues. Spring events are local to the publishing instance. Multi-node delivery to browsers will require fan-out and reconciliation.
- Full-history requests can use substantial bandwidth and hold a database connection while streaming. The log grows continuously. Plan archival and monitoring before sustained production use. The dashboard uses JavaScript numbers, which represent sequence integers exactly through 2^53 − 1. Polling cannot deliver the future one-second WebSocket latency target.

## Planned interaction and AI isolation

Serialize prediction writes with the first delivery of the over. Enforce a unique game, innings, over and user key. Store settlement once per prediction so retries cannot inflate rankings. Publish leaderboard updates after commit.

Apply a rolling per-user chat limit before moderation. Publish accepted messages only, reject abuse with 422 and withhold messages if moderation fails. Keep provider calls outside database transactions. Use separate bounded background work for commentary, keyed by delivery identity. Send only ball data. For Q&A retrieve supported statistics first, refuse unsupported questions and constrain answers to retrieved facts. Test timeouts and provider failures without live API keys.

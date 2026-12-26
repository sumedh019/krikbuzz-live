# Architecture

## Development and production

The browser requests the React app from Vite on port 5173. Vite proxies relative /api requests and /ws upgrades to Spring Boot on port 8080. This keeps development requests same-origin. In the [production stack](PRODUCTION.md), Nginx serves Vite assets, terminates TLS and proxies /api and /ws to the private backend. Its upstream uses Docker DNS to follow backend replacements. The proxy replaces forwarded headers with the actual HTTPS scheme and full authority including any nonstandard port. Spring compares that origin to the browser Origin header. Never expose the backend port directly or trust arbitrary proxies.

The edge limits bodies to 8 KiB, login and signup traffic to 10 requests/minute per address with 10 burst slots, and upgrade attempts to five/second per address with a burst of 128. It admits at most four concurrent REST replays per IP and twelve per server. Excess attempts receive 429 before any history starts. The limits assume direct traffic. Check client addressing before putting another load balancer in front. TLS and security headers protect the origin, including a self-only script policy, restricted connections and frame blocking. Read-only application containers run without Linux capabilities or root privileges. PostgreSQL bootstrap and application roles are separate.

The public health controller returns a fixed liveness response. The UI checks it on mount, when the network returns and on manual retry, with a five-second timeout. A successful check confirms HTTP reachability only. The production-only /internal/ready check reads the latest persisted demo ball and dispatch lag. Nginx blocks it externally. Structured logs and operational checks are described in the production guide.

Spring Boot connects to PostgreSQL over JDBC. Flyway records migration history in public and V1 creates the krikbuzz schema. Hibernate validates mappings and uses that schema by default. Future migrations should explicitly qualify table names. Both Compose files persist PostgreSQL in separate named volumes. Only development publishes the database and Redis ports on loopback. Redis is provisioned for later work and has no application client yet.

## Authentication and authorization

V2 creates krikbuzz.users with a UUID primary key, normalized unique email, display name, BCrypt hash, constrained FAN or ADMIN role and timestamp with time zone. Hibernate validates the mapping. Registration uses a single transactional PostgreSQL insert with ON CONFLICT (email) DO NOTHING. The unique index serializes competing registrations. Only the successful insert receives a token. A duplicate returns 409 without exposing SQL details.

1. JSON request DTOs trim names and normalize email with locale-independent lowercase. Validation runs before hashing. Passwords retain whitespace and must fit BCrypt's 72-byte UTF-8 limit. The server fixes the public role to FAN.
2. Signup hashes with BCrypt cost 12. Login checks the stored hash or performs a dummy check for an unknown email. Both credential failures return the same 401. Responses contain an explicit safe profile and a signed token. Sensitive DTO string representations are redacted.
3. Spring Security and Nimbus sign HS256 tokens with a dedicated environment key. Generate at least 32 random bytes and encode them as Base64. Startup rejects missing, malformed, short or obviously repetitive keys. Use the same key and synchronized clocks across instances. Rotation invalidates existing tokens.
4. The resource server verifies the signature and checks issuer, audience, UUID subject, issue time, expiry and configured lifetime before loading the current role from PostgreSQL. A deleted user loses access immediately. Each authenticated request incurs an indexed database lookup. The server ignores client-supplied roles.
5. The filter chain permits public GET health, matches, balls, leaderboard, prediction windows, chat history and /ws as well as POST signup and login. Prediction submission, chat and ask require a verified identity. Simulation requires ADMIN. Other routes are denied by default. Missing or invalid authentication returns 401. Authenticated denials return 403. The matches list, ball history, anonymous WebSocket, prediction, leaderboard, chat, Ask the Match and administrator simulation routes are implemented.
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
3. After commit, a separate transaction locks delivery_dispatch and walks the persisted log from published_seq + 1 through the writer's sequence. If a later writer gets there first, it publishes predecessors in order. Spring listeners receive immutable BallEvent records. On failure the cursor rolls back and the next write retries. Consumers must deduplicate by match and sequence because crashes or listener failures can repeat notifications. The dispatcher retries a final pending event on the next successful write. The socket hub also reconciles independently. Keep synchronous listeners short.
4. REST replay reads last_seq once, then walks indexed (match_id, seq) ranges of at most 128 immutable events through that watermark. Each query releases its connection before the servlet writes any of its page. A short page signals data loss and aborts the request. Each page can include the latest optional commentary. No client can extend this response indefinitely by generating balls. The next request or WebSocket replay picks up subsequent commits. The response is still one uncapped ordered array after an exclusive nonnegative signed BIGINT cursor.

## Over predictions

V5 adds krikbuzz.predictions and matches.leaderboard_version. Each pick has a UUID, a user foreign key, a public match foreign key, the target cycle, innings number and over, predicted and actual buckets, status, points and submission/settlement instants. The database enforces uniqueness on (match_id, user_id, cycle_id, innings, over_number). A partial pending index supports settlement. The natural key (match_id, cycle_id, innings) corresponds to the existing unique innings key and allows the opening pick to precede creation of its innings UUID.

1. PredictionWindows reads the active innings. Unless complete, its first over with started=false is eligible. An additional window targets innings 2 over 1 in the same cycle during innings 1, or innings 1 over 1 in the next cycle during innings 2. These always have distinct innings numbers. No game state is pre-created. Supplying matchCycleId prevents an old request from selecting an identically numbered future window.
2. On submission, the service takes the same PostgreSQL match row lock as delivery generation **before** reading eligibility. It checks the optional cycle and inserts for the verified JWT subject with ON CONFLICT DO NOTHING. A competing delivery either sees the committed pick or closes the window first. Both code paths lock match before touching predictions. The invariant holds across application processes. HTTP reads use repeatable read and never reserve a window.
3. MatchStore increments attempts on every delivery, including extras. The first attempt locks that over. The sixth legal ball triggers PredictionSettlement inside the same transaction as scoring. It reads persisted completed and runs, including extras. The 0–5, 6–10 and 11+ buckets earn 10/3/0 for exact, adjacent and opposite picks. A terminal sixth legal ball settles before remaining pending picks in that innings are voided. A partial final over and later unplayed overs receive zero and are excluded from rankings. Future innings and cycles are untouched.
4. Only PENDING rows can change. Each scoring batch with settlements increments the independent leaderboard version once. Rollback undoes delivery, points and version together. Restarts and repeated events cannot apply points twice. V8 backfills krikbuzz.standings by match and user from SETTLED picks. An UPDATE RETURNING statement feeds a transactional upsert of points, settlement count and exact hits from changed rows only. The index follows ranking order. A repeatable-read snapshot returns the version and all ranked fans across cycles. Points descending, exact count descending and user UUID ascending give deterministic positions. The response exposes display names, aggregate counts and a caller-relative flag. It omits account IDs and contact fields.
5. The hub's existing 300 ms reconciliation reads the committed version with the ball head. A single replaceable value per viewer tracks the latest version. The normal serialized writer emits a leaderboard notification when that value exceeds its last notification. It can collapse intermediate changes without occupying any ball queue slots. No socket or ranking query runs in the scoring or dispatch transaction. Reconnecting clients reload both HTTP views even if they missed a notification.
6. React routes leaderboard versions separately from delivery sequences. It refreshes predictions at over and innings boundaries, after submission and on ranking changes. Login, logout and reconnect refresh the views. A choice is bound to a specific cycle, innings and over so a 409 cannot silently move it to the next window. See the [API examples](../README.md#over-predictions-and-leaderboard).

**Limits.** The full board still returns one row per ranked fan. Its cost grows with fan count instead of historical prediction count. Large fan counts could cause simultaneous reads on a version change, and a very popular over would increase the duration of its settlement transaction. Measure before adding cached public rankings or an optional paginated view. The browser displays recent personal picks only. There is no editable prediction or historical leaderboard replay.

## Native WebSockets and reconnects

**Walkthrough.** PostgreSQL holds the ordered stream. A viewer joins its match before taking a snapshot of the stream head. One writer replays history, then sends buffered arrivals, advancing only one sequence at a time. A reconnect repeats the same process with the viewer's last applied sequence. The socket can disappear without losing the underlying score or delivery history.

### Handshake and ordered handoff

1. Spring Security permits anonymous GET /ws. SocketConfig checks the two required query parameters, verifies match existence and rejects a cursor beyond last_seq. Spring enforces same-origin browsers plus configured exact origins. See the [connection contract](../README.md#live-websocket-api). No user claims or secrets travel in the URL.
2. BallHub atomically adds the subscriber to the match's copy-on-write membership set. A new room starts its shared live cursor at the head observed during the handshake. **Only after registration** does the subscriber writer read a fresh high-water mark H from matches.last_seq. These reads serve different purposes.
3. DeliveryLog selects immutable event JSONB for (since, H] in ascending pages of 64 using the match and sequence index. The writer releases each JDBC connection before sending. The same writer drains a bounded FIFO for live frames after replay. It ignores seq ≤ cursor, fills any missing range through seq − 1 from PostgreSQL and sends only cursor + 1. It advances after send returns. If a required row is absent it closes the stream so the client can retry.
4. Every commit through H is visible to replay because sequence allocation, insert and head advancement are atomic. For a commit after H, membership already exists before the live reader can observe the row. Any fan-out that captured an earlier membership snapshot had already read its rows before H and is covered by replay. Overlap is safe because only one writer owns the cursor. There is no unsubscribe or queue swap at the boundary.
5. The synchronous BallDispatcher listener only raises an atomic per-match target using max. A separate worker checks rooms every 15 ms, reads committed rows through that target once per room and offers the same frames to subscribers. It reconciles each active head every 300 ms even without notifications, so a failed dispatch of the last ball heals independently. Repeated or delayed notifications cannot rewind the target. Read failures retain the cursor and retry after one second. Scoring rollback creates no visible row.

### Isolation and client recovery

- A direct-handoff executor caps writer threads at 128 per instance with no waiting task backlog. One writer serializes data, ping and normal closure for a viewer. Each viewer buffers 128 live frames, plus at most one replay page in the writer. Fan-out never waits for queue space. Overflow or exhausted capacity requests closure with 1013. Tomcat blocking sends time out after three seconds. A broken transport may close before a status arrives. A blocked write occupies only its assigned thread and holds no transaction.
- A ping goes out every 15 seconds. Missing pongs for 45 seconds, protocol violations, closed transports and send failures retire the subscriber. The writer removes it in a finally block and the last departure removes the room. Client application frames cannot mutate state.
- useLiveMatch loads the scoreboard, requests recent history from max(0, seq − 24), then opens a same-origin ws/wss connection after the latest applied sequence. Intervening commits are in replay. Only the newest 24 attempts stay in React state. A valid next ball replaces the entire scoreboard and updates the current-innings feed. Duplicates have no effect.
- The client retires a gapped or invalid stream, loads REST history after the last good sequence and reconnects. Ordinary disconnects resume directly via WebSocket. Retry delay starts at 250–500 ms and doubles up to a jittered 7.5–15 seconds, resetting after a valid delivery. Offline pauses retries. Online reconnects immediately. Obsolete callbacks cannot advance the cursor. Unmount cancels requests, timers, network listeners and the socket.
- [Local load test and measurements](../README.md#reproduce-the-local-latency-and-replay-checks) cover the single-host demo. PostgreSQL integration tests pause replay while committing balls, inject a dispatch failure, isolate a blocked writer and reconnect across application restarts.

### Scaling and future integration

The first limit at 100,000 fans is the explicit 128-writer ceiling. Raising it alone would exhaust thread and socket resources. Connection buffers, copy-on-write membership churn, outbound bandwidth and simultaneous database replays would follow. Partition sockets across instances, use nonblocking writes with bounded per-session memory, limit reconnect admission and share recent immutable replay pages before targeting that scale. Limit handshake rates at the edge.

The registry and Spring events are local to one process. A future Redis Pub/Sub channel could relay (matchId, seq) notifications to each instance's room target after commit. Retain periodic database reconciliation because Pub/Sub can lose messages. Commentary also needs cross-instance notifications before running multiple socket hubs.

### Other limitations

- Full-history requests still consume bandwidth and a servlet thread while streaming, so retain the last applied cursor. The log grows continuously. Plan archival and monitoring before sustained production use. The dashboard uses JavaScript numbers, which represent sequence integers exactly through 2^53 − 1.

## Fan chat and moderation

V6 adds three PostgreSQL tables. The chat stream is scoped to the public match ID across cycles. The [chat API](../README.md#fan-chat-and-gemini-configuration) exposes only the display name at posting, text, time, match and independent chat ID.

1. Spring Security verifies the JWT before MVC handles the request. An interceptor reserves a submission attempt before body parsing. ChatRateLimit takes a short PostgreSQL NO KEY UPDATE lock on the user row, samples the database clock after acquisition, removes expired timestamps and reserves a slot in chat_attempts. The sixth request within ten seconds returns 429 with Retry-After. Refusals at capacity do not extend the window. The reservation commits independently, including when validation or moderation later fails. At most five timestamps remain per user, pruned on their next attempt or account deletion. This serializes a user's attempts across matches and instances without storing rejected content.
2. ChatService validates text and match existence before contacting the provider. AiProvider keeps trusted instructions separate from the untrusted message. GeminiProvider sends a header credential to a fixed HTTPS origin, requests schema-constrained output, checks provider safety flags and requires one completed candidate. Strict JSON parsing rejects duplicate keys and trailing content. Only a single decision field with the exact value ALLOW authorizes an insert. BLOCK and explicit safety refusals return 422. Malformed, unavailable and timed-out decisions fail closed with 503. Responses and provider exceptions are never returned to clients.
3. Moderation runs on the submitting request with a maximum of eight simultaneous calls per JVM, no waiting queue for the provider, a deadline and cancellation. It holds no JDBC connection, transaction or match lock. There is no provider call on the simulator, dispatcher or WebSocket workers.
4. After approval, one short transaction increments chat_heads and appends chat_messages under primary key (match_id, id). The counter row orders concurrent approvals by persistence and rolls back with the message. A dedicated hub worker reads only committed rows in pages of 32 every 150 ms per active room. It starts after each viewer's handshake chat head, shares the query from the lowest queued ID and skips overlap. A failed read leaves the cursor available for retry. Chat avoids the ball dispatcher and the leaderboard version.
5. Each subscriber has a bounded 64-message chat queue. Its single writer checks for balls before each chat send. Overflow closes the slow session for reconnect. The dashboard fetches a latest page after opening the socket, merges history, POST responses and live messages by ID, and follows forward pages after reconnect. It retains up to 100 messages and renders names and bodies as React text. No chat event can advance the ball cursor.

**Limits.** Chat history currently has no retention policy. Moderation can make classification errors, and blocking requests still occupy a bounded number of HTTP threads. High-volume deployments should also enforce body and admission limits at the edge. Account display names are public and are outside message moderation. Genuine Gemini service availability, quota and quality depend on the configured project.

## Phase 7 commentary

The delivery transaction inserts one factual line into krikbuzz.commentary under the delivery's composite key (match_id, seq). This provides a durable job and fallback in one row. A rollback removes both. No Gemini call, future wait or network activity occurs in scoring, prediction settlement, BallDispatcher or socket writers. Repeat dispatches cannot create jobs. REST joins the latest line without changing the persisted ball JSON or the balls array contract. V1–V6 remain unchanged. Flyway history stays in public.

Five recurring workers check for due jobs independently of Spring's simulation scheduler. Each uses one autocommit UPDATE with FOR UPDATE SKIP LOCKED to claim a committed delivery and read its immutable JSON. There is no per-delivery executor queue. The first claim has a 25-second lease, longer than the maximum 15-second provider deadline. An abandoned claim may run once more, with the attempt number fencing late writes. The second claim removes the item from the pending index immediately. If that process also dies, the durable fallback remains. Provider errors, safety blocks, exhausted budgets, invalid compositions and work older than one minute keep the factual line without retries. Historical deliveries predating V7 are never sent for backfill. This limits spend on downtime and keeps historical data intact.

Gemini receives a closed vocabulary from the delivery's names, outcome, team, post-ball totals and overs. It composes a single short line from those facts. The server matches the entire line to an allowed opening, separator and ending. This limits variety but excludes invented shot direction, unsupported actions and fabricated scores. Only an accepted model composition is labeled AI. A fallback uses the recorded outcome alone, including extras and bowled dismissals. Generation order can differ from scoring order.

An autocommitted completion publishes a local commentary event. The existing writer serializes a separate bounded queue of 64 updates, checks the ball queue first and delays each update until its referenced ball has been sent. Overflow requests reconnection. After registration and ball replay, the writer reads recent committed AI lines for the last 24 sequences. Earlier completions are in that snapshot and later completions enter the queue. The browser merges by public match ID and sequence, ignores duplicates, evicted rows and downgrades, and never moves the ball cursor on commentary. REST history and this reconnect snapshot also repair a process failure between commit and notification. The current single-instance event bus does not notify other JVMs.

## Ask the Match

1. Spring Security validates the Bearer token. The controller bounds input to one line of up to 200 UTF-16 units. PostgreSQL atomically reserves one request every three seconds per user. Four non-waiting admission slots, a separate persistent quota and the existing Gemini timeout protect moderation, commentary and scoring.
2. Before calling the provider, MatchFacts captures the match cycle, last committed sequence, current scoreboard and both fictional squads in a short REPEATABLE READ transaction. The transaction closes before network I/O. Obvious injection attempts, credential requests and external records are screened locally. Remaining question text is untrusted input in a separate user message. Gemini receives no account data, stored scores, raw tables or database credentials.
3. Gemini can return QUERY, CLARIFY or UNSUPPORTED. A query response contains one to three CricketQuery objects. Each names an allowed metric, an operation (total, leaders, first or last event, equal-stage comparison) and optional role, name, team, innings, over window and cycle. The server checks exact field names, JSON types, enums, positive cycle numbers, over bounds, ordering and compatible combinations. It rejects unsupported parameters, generated SQL, result values and model-written answer text. The response schema constrains generation and Java independently validates every query before execution.
4. Player and team mentions must occur in the question. A canonical name always comes from the captured roster. Normalization ignores case, punctuation and accents. Team aliases and exact full or component names are accepted. Names of at least four characters permit one edit, and those of nine or more permit two, including adjacent transpositions. Equal nearest matches prompt clarification. Current striker, partner and bowler selectors use the captured scorecard. The server never prints a model-supplied name.
5. One fixed parameterized PostgreSQL query per distinct selected cycle reads immutable events through the captured sequence, ordered by sequence. A request reads at most three cycles, each with up to 240 legal deliveries plus illegal attempts. This avoids scanning the entire history and keeps later commits and rollovers out of the answers. The server scopes by innings and over before selecting individual deliveries. It computes counts, first/last events and tied leaders from these facts. Current and historical contexts use the same scoring logic. No model field becomes SQL or executable code.
6. Team runs include extras. Batters receive runs off the bat and face all attempts except wides, consistent with this simulator. Bowling runs exclude byes and leg byes. Dot counts include scoreless wickets and exclude illegal attempts. A run rate or economy divides runs times six by legal balls. Strike rate divides batting runs times 100 by balls faced. Zero denominators are unavailable. A same-stage comparison takes the smaller legal-ball count and stops each side at that legal delivery, including preceding extras and excluding trailing attempts. The previous completed over uses integer division by six. Powerplay and other incomplete windows carry a partial or in-progress label.
7. The response remains a single answer string. The dashboard renders each newline-delimited fact separately as text and distinguishes clarification, missing data, refusal and provider failure. A clarification requires a new standalone question. The plan is semantically interpreted by Gemini, so a valid but unintended filter is possible. Structured validation limits what can be selected and only database facts can supply statistics. CI uses deterministic plans to exercise the query engine independently of interpretation quality.

Example internal plan for a compound question about wickets and dot balls in the last completed over

```json
{
  "status": "QUERY",
  "queries": [
    {"metric":"WICKETS","window":"LAST_OVER"},
    {"metric":"DOTS","window":"LAST_OVER"}
  ]
}
```

## Provider isolation and operations

The shared Gemini REST adapter uses a fixed HTTPS endpoint, header credentials, separate system instructions, JSON response schemas and strict parsing. It leaves sampling at the model default. No secret or provider response belongs in logs. Moderation and Q&A have separate non-waiting concurrency caps of eight and four. Five independent slots serve commentary. PostgreSQL upserts into krikbuzz.ai_usage reserve each feature's own calendar minute and UTC day allowance across restarts. Calls that fail still spend a reservation. The project may impose different shared limits, token caps and reset windows. See [configuration and operating costs](../README.md#gemini-budgets-and-coverage). An upstream 429 starts a shared per-process cooldown. Chat fails closed and the simulator continues unchanged.

For a walkthrough, delay the provider for longer than a delivery interval. Watch the score advance with a Fallback badge, then watch the specific earlier line upgrade to AI. Disconnect and resume with the last ball sequence. Compare the feed with REST and ask for the previous over. Compare the answer with the six legal balls and any extras. An external sports question should be refused.

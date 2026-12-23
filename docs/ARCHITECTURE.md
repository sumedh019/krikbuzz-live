# Architecture

## Running in Phase 1

The browser requests the React app from Vite on port 5173. Vite proxies relative /api requests to Spring Boot on port 8080. This keeps development requests same-origin. A future production host should route /api and WebSocket upgrades on /ws to the application.

The public health controller returns a fixed liveness response. The UI checks it on mount, every 15 seconds and on manual retry, with a five-second timeout. A successful check confirms HTTP reachability only. After startup a database outage would require a separate readiness check.

Spring Boot connects to PostgreSQL over JDBC. Flyway records migration history in public and V1 creates the krikbuzz schema. Hibernate validates mappings and uses that schema by default. Future migrations should explicitly qualify table names. Compose persists PostgreSQL in a named volume and binds both services to loopback. Redis is provisioned for later work and has no application client yet.

## Planned module boundaries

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

## Planned write and replay path

1. Lock the match row in a short transaction. Check the next due time under the lock so concurrent schedulers cannot advance the same tick. Keep a game identifier distinct from the public demo ID.
2. Allocate the next sequence from the locked, persistent match counter. Insert a delivery with unique (match_id, seq), update the score and advance the counter atomically. Wides and no-balls still consume sequence numbers. Compute run rate from legal balls. Resets change the game identifier and preserve the counter.
3. Commit before notifying subscribers. Use the delivery log for recovery if notification fails. Dispatch in sequence order with bounded per-session queues. Disconnect slow clients so they can replay. Measure commit-to-receipt latency against one second.
4. On reconnect, register a buffering subscriber before reading the committed high-water mark. Read ordered rows after the exclusive cursor through that mark. Drain buffered events under the same serialized writer, discarding already sent sequences and fetching missing rows from PostgreSQL. Switch to live mode without releasing ordering control. Clients retain the last applied sequence per match and ignore duplicates.
5. For future multi-instance operation, publish committed identifiers through Redis Pub/Sub. Each node reads durable rows and periodically reconciles its cursor to recover lost notifications. PostgreSQL remains authoritative.

## Planned interaction and AI isolation

Serialize prediction writes with the first delivery of the over. Enforce a unique game, innings, over and user key. Store settlement once per prediction so retries cannot inflate rankings. Publish leaderboard updates after commit.

Apply a rolling per-user chat limit before moderation. Publish accepted messages only, reject abuse with 422 and withhold messages if moderation fails. Keep provider calls outside database transactions. Use separate bounded background work for commentary, keyed by delivery identity. Send only ball data. For Q&A retrieve supported statistics first, refuse unsupported questions and constrain answers to retrieved facts. Test timeouts and provider failures without live API keys.

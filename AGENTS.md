# Krikbuzz Live engineering guide

Build an AI-powered real-time cricket match centre incrementally. The hiring assignment has a one-week target. Work only on the requested phase. Check docs/ROADMAP.md for acceptance criteria and docs/ARCHITECTURE.md for design context. Keep changes small, reviewable and independently testable. Never auto-merge into main or deploy without explicit direction.

## Scope and stack

Phase 1 covers the application skeleton, development infrastructure, migrations, health API, connection UI, tests and documentation. Later requirements below are design constraints. Add dependencies and feature packages when their phase needs them.

- Use Java 21, Spring Boot 3.x and the checked-in Maven Wrapper. Prefer Spring Boot dependency management for compatible stable versions.
- Use React, Vite, strict TypeScript and Tailwind CSS. Commit package-lock.json with dependency changes and use npm ci for reproducible builds.
- Use PostgreSQL, Spring Data JPA and Flyway. Docker Compose runs local PostgreSQL and Redis.
- Use Spring Security with JWT and BCrypt, native WebSockets without STOMP or SockJS, and Gemini behind a provider interface. Redis Pub/Sub supports later multi-instance fan-out.
- Avoid microservices and additional infrastructure.

## Public contract

Keep these paths and fields stable. Replace :id with a match ID. Required body fields are JSON. Use Authorization: Bearer <token> for protected HTTP endpoints.

| Method and path | Required behavior |
| --- | --- |
| GET /api/health | Public HTTP 200 with exactly {"status":"ok"} |
| POST /api/auth/signup | email, password, name → token and user |
| POST /api/auth/login | email, password → token and user |
| GET /api/matches | List matches |
| GET /api/matches/:id/balls?since=seq | {"balls":[...]} ordered by increasing seq strictly after the cursor |
| WebSocket /ws?matchId=id&since=seq | Replay then stream. Each ball includes type="ball" and increasing integer seq |
| POST /api/matches/:id/predictions | innings, over, bucket |
| GET /api/matches/:id/leaderboard | Live rankings |
| POST /api/matches/:id/chat | text. Abusive messages return HTTP 422 |
| POST /api/matches/:id/ask | question → {"answer":"..."} |
| POST /api/matches/:id/simulate | Admin only |

## Domain invariants

- Keep demo running forever with at least one delivery every three seconds. Reset cricket state between games while preserving a strictly increasing per-match integer sequence through resets and restarts.
- Account for legal deliveries, extras, wickets, overs and run rate. Test invalid balls, innings boundaries and zero legal balls.
- PostgreSQL is authoritative. Persist and commit before broadcasting to all subscribers within one second. Guarantee ordered reconnect replay without gaps or duplicates, including concurrent live writes. Use database constraints and transactional locking to coordinate writers across instances.
- Accept one prediction per user per over, scoped to the game and innings. Lock when the over starts. Buckets in order are 0-5, 6-10 and 11+. Award 10 for correct, 3 for adjacent, otherwise 0. Settle once and update the live leaderboard.
- Limit real-time chat to five messages per user per rolling ten seconds. Moderate with AI before publication.
- Generate asynchronous commentary exclusively from ball data. Ground Q&A in stored match statistics and refuse unsupported questions. Never block generation or broadcast on AI. Isolate provider timeouts and failures.
- Keep the mobile-first scoreboard responsive and accessible. Provide meaningful loading, empty and error states, semantic controls, keyboard access and text alternatives to color.
- Defer horizontal scaling, AI innings summaries, offline PWA support, wicket notifications and voice Q&A to later enhancements.

## Coding and security

- Use a modular monolith under com.krikbuzz.live. Group by feature in auth, match, simulator, websocket, prediction, chat, ai, config and common. Keep common small. Respect feature boundaries through service APIs.
- Keep controllers thin. Use explicit DTOs, Bean Validation, constructor injection, transactional service methods for business operations and centralized error handling. Keep entities internal. Use Java records for simple immutable payloads.
- Add versioned SQL under backend/src/main/resources/db/migration. Qualify application objects with krikbuzz. Never edit applied migrations or let Hibernate mutate schema.
- Enforce fan and admin roles on the server. Derive identity from verified credentials. Never trust client roles, scores, timestamps or lock decisions. Hash passwords with BCrypt. Never expose internal errors, credentials, JWTs or provider keys in logs or responses.
- Supply secrets via environment variables. Keep .env private, update .env.example with safe placeholders, and keep secrets out of VITE_* variables.
- Use four spaces in Java and two in TypeScript. Prefer small typed components and focused services. Cancel obsolete requests, clean up effects and render untrusted content as text.

## Verification

Run backend ./mvnw clean verify, frontend npm ci, npm test and npm run build from their respective directories. Validate docker compose config --quiet with local settings and smoke-test the stack when available. Update documentation for changed setup or behavior.

Use JUnit 5 and Mockito for services, MockMvc for API contracts, PostgreSQL Testcontainers for migrations and concurrency, Vitest for frontend behavior and k6 for load and latency. Use deterministic clocks, random sources and fake AI providers. Exercise denied access, invalid requests, simultaneous submissions, restart recovery, reconnect races and provider failures as those features arrive. Record commands, actual results and blockers. Never mark skipped or unexecuted tests as passing.

# Krikbuzz Live

Watch a continuously simulated India vs Australia T20, predict an upcoming over, join moderated chat and ask questions about stored match data. Squads and results are fictional. No external cricket feed is required.

[Local setup](#run-locally) · [Production guide](docs/PRODUCTION.md) · [Architecture](docs/ARCHITECTURE.md) · [API](#api-at-a-glance) · [Tests](#build-and-test) · [Load results](#reproduce-the-local-latency-and-replay-checks)

**Submission status.** The single-host Docker stack has been tested locally over HTTPS and WSS. Public deployment, public latency and live Gemini availability require separate verification. The [production guide](docs/PRODUCTION.md#disposable-production-checks) includes a Docker-only application build and an isolated test configuration.

## How it works

```text
Browser   HTTPS + WSS   Nginx   /         React 19 + TypeScript + Tailwind
                           │    /api, /ws
                           ▼
                    Spring Boot 3 / Java 21
                  ┌────────┴─────────┐
            PostgreSQL 17       Gemini provider
       events, stats and picks  bounded feature quotas
```

A modular monolith shares a PostgreSQL transaction for match state, delivery persistence and prediction settlement. A committed event wakes the native WebSocket hub. Each viewer resumes after the last applied sequence. Gemini works outside scoring transactions. The dashboard can render a factual line immediately and upgrade that exact ball when validated commentary arrives. Vite provides the development proxy. In production, Nginx serves the compiled assets and terminates TLS.

## Assignment walkthrough

1. **Live scoring and replay.** Open the dashboard anonymously. Watch legal balls, extras, strike changes and live figures. Go offline for several deliveries and reconnect. Compare the restored feed with [REST replay](#match-api). The public ID stays `demo` and sequence numbers continue across games and restarts.
2. **Accounts and predictions.** [Sign up](#authentication), predict the next unstarted over and observe the first attempt lock it. Six legal balls settle picks using all team runs. A second browser sees the [live ranking](#over-predictions-and-leaderboard) update. A fan cannot use the simulator control.
3. **Moderation and commentary.** With Gemini configured, send a friendly message and verify it appears in a second tab. Abusive submissions are blocked. Watch individual [commentary](#ball-commentary) lines change from Fallback to AI without changing delivery order.
4. **Grounded Q&A.** Ask for wickets and dot balls in the previous over. Check the answer's match, innings and ball number against the feed. Try an ambiguous name or a request for a real-world statistic. The model selects a query and the server calculates the answer. See [Ask the Match](#ask-the-match) and [quota requirements](#gemini-budgets-and-coverage).

## API at a glance

All paths below use the browser origin. Replace `{id}` with `demo`. Protected requests use an Authorization Bearer JWT. Tokens stay in browser memory, so refresh requires a new login.

| Interface | Access | Contract |
| --- | --- | --- |
| GET /api/health | Public | `{"status":"ok"}` |
| POST /api/auth/signup and POST /api/auth/login | Public | Email and password, plus name for signup. Returns token and user |
| GET /api/matches | Public | Current scoreboard, cycle and sequence |
| GET /api/matches/{id}/balls?since=42 | Public | `{"balls":[...]}` in ascending order, exclusive cursor |
| [WSS /ws?matchId=demo&since=42](#live-websocket-api) | Public | Read-only ball stream with replay and independent updates |
| GET /api/matches/{id}/predictions | Public | Windows plus personal picks when signed in |
| POST /api/matches/{id}/predictions | Signed in | innings, over, bucket and optional matchCycleId |
| GET /api/matches/{id}/leaderboard | Public | Cumulative version and entries |
| GET /api/matches/{id}/chat | Public | Bounded message history |
| POST /api/matches/{id}/chat | Signed in | text. Moderated message, 422 on abuse or 429 on excess attempts |
| POST /api/matches/{id}/ask | Signed in | question → `{"answer":"..."}` |
| POST /api/matches/{id}/simulate | Admin | One committed delivery |

## Prerequisites

- JDK 21 with javac on PATH. Maven Wrapper downloads Maven 3.9.11.
- Node.js 22.13+ on the 22.x line or Node.js 24 LTS with npm.
- Docker with Compose v2 supporting --wait.
- Bash or Windows PowerShell. Start each terminal at the repository root. First-time setup requires network access.

## Run locally

**1. Configure local credentials.** Copy the template once.

```bash
cp .env.example .env
```

Edit .env and fill in POSTGRES_USER and POSTGRES_PASSWORD. Use a local username starting with a letter and a long random password. Stick to letters and digits so the file works with both Bash and Compose. For example, generate a password with `openssl rand -hex 24`. Keep .env private. Change POSTGRES_PORT or REDIS_PORT if 5432 or 6379 is busy.

Generate a dedicated signing key with `openssl rand -base64 32` and paste the single line into JWT_SECRET in .env. If upgrading from Phase 1, add the new settings from .env.example to your existing file. Keep the key stable between restarts. Never commit it or pass it to Vite. Set JWT_LIFETIME to an ISO 8601 duration between one second and 24 hours. The default is PT1H.

Leave ADMIN_EMAIL, ADMIN_PASSWORD and ADMIN_NAME blank to skip provisioning. To bootstrap an administrator, set all three before startup, then remove them after a successful start. A partial or invalid configuration fails startup. Repeated starts preserve an existing administrator's password and name. An existing fan with the same email causes startup to fail. Choose a separate address. Use real environment variables or a secret manager outside local development.

**2. Start infrastructure and the backend.** Compose reads .env automatically. Export the same settings for Spring Boot in this terminal.

```bash
docker compose config --quiet
docker compose up -d --wait
set -a
source .env
set +a
cd backend
./mvnw spring-boot:run
```

Flyway creates the application schema at startup. Existing Phase 1 and Phase 2 databases upgrade automatically. The PostgreSQL image applies initial credentials only on first creation of the data volume. If credentials change later, update the database role too. Redis is local development infrastructure for a future phase.

**3. Check the API and start the frontend** in another terminal.

```bash
curl -fsS http://127.0.0.1:8080/api/health
cd frontend
npm ci
npm run dev
```

Expect `{"status":"ok"}`. Open [localhost:5173](http://localhost:5173) or the URL shown by Vite. The page should display **Backend connected**. If unavailable, check the Spring Boot logs and `docker compose ps`, then use the refresh button. Vite proxies /api requests and /ws upgrades to port 8080. The match badge changes from **Connecting** to **Live** when the socket opens.

**4. Stop local services.** Press Ctrl+C in both application terminals, then run `docker compose down` from the root. The database volume persists.

## Windows PowerShell

Start Docker Desktop with Linux containers. From the repository root, create the file if needed and generate a key once.

```powershell
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
$bytes = New-Object byte[] 32
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($bytes)
$rng.Dispose()
[Convert]::ToBase64String($bytes)
```

Set JWT_SECRET to the generated line. Fill the database settings as above. For the following loader, use simple unquoted KEY=value lines without inline comments. Run this block on each start.

```powershell
docker compose config --quiet
docker compose up -d --wait
Get-Content .env | ForEach-Object {
    if ($_ -match '^([A-Z_]+)=(.*)$') {
        [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2], 'Process')
    }
}
Set-Location backend
.\mvnw.cmd spring-boot:run
```

From a second terminal at the repository root, run the frontend.

```powershell
Invoke-RestMethod http://127.0.0.1:8080/api/health
Set-Location frontend
npm.cmd ci
npm.cmd run dev
```

For verification, run `.\mvnw.cmd clean verify` in backend and `npm.cmd test` and `npm.cmd run build` in frontend.

## Simulated T20

Opening the dashboard requires no login. The match ID is always `demo`. India bats first against Australia using fictional lineups. All deliveries and results are simulated. The dashboard loads a REST snapshot, keeps the latest 24 attempts and shows live deliveries for the current innings. Use **Sign in** in the header for account access.

| Setting | Default | Effect |
| --- | --- | --- |
| WS_ALLOWED_ORIGINS | empty | Same-origin browsers by default. To allow additional sites, supply comma-separated exact HTTP(S) origins such as `https://fans.example.org`. Wildcards fail startup. |
| SIMULATION_ENABLED | true | Set false for manual-only operation or isolated tests. |
| SIMULATION_INTERVAL_MS | 2500 | Minimum interval between automatic attempts in milliseconds. The scheduler checks due times every 100 ms. Keep the default for the live demo. |

The first attempt is due on startup. Stopping the application preserves the score, sequence, pending free hit and next due time. Restarting resumes with a single due delivery without backfilling downtime. The next attempt after the first innings starts the chase. The next attempt after the result starts a new cycle. Retain the PostgreSQL volume to retain this history.

### Match API

```bash
curl -fsS http://127.0.0.1:8080/api/matches
curl -fsS 'http://127.0.0.1:8080/api/matches/demo/balls?since=42'
# Supply a valid admin token from login in the shell environment.
curl -fsS -X POST -H "Authorization: Bearer $ADMIN_TOKEN" http://127.0.0.1:8080/api/matches/demo/simulate
```

**GET /api/matches** returns a public array. Each entry carries its public ID, simulation flag, latest committed sequence (zero before play), current game number and scoreboard. Example after a two-run first ball:

```json
[{
  "id": "demo", "simulated": true, "seq": 1, "matchCycleId": 1,
  "scoreboard": {
    "inningsId": "de0f3630-1c89-41c0-aa23-6166008b5b16", "innings": 1,
    "battingTeam": "India", "bowlingTeam": "Australia",
    "runs": 2, "wickets": 0, "legalBalls": 1, "overs": "0.1", "extras": 0,
    "runRate": 12.0, "target": null, "requiredRunRate": null,
    "striker": {"id":1,"name":"Aarav Sen","runs":2,"balls":1,"fours":0,"sixes":0,"dismissed":false},
    "nonStriker": {"id":2,"name":"Kiran Dev","runs":0,"balls":0,"fours":0,"sixes":0,"dismissed":false},
    "bowler": {"id":18,"name":"Finn Walker","legalBalls":1,"runs":2,"wickets":0},
    "freeHit": false, "inningsComplete": false, "result": null
  }
}]
```

Player names in the scoreboard describe the next attempt during play. A completed innings retains the last bowler. The striker is null after a terminal dismissal. The second innings has an integer target and a numeric required run rate until completion. The result is null until game end, then a win margin or `Tie`.

**POST /api/matches/{id}/simulate** requires an ADMIN Bearer token and no body. Success is HTTP 200 with one committed ball event. An absent or invalid token returns 401 and a fan receives 403. Each successful call adds an attempt independently of the automatic clock. Example:

```json
{
  "type": "ball", "matchId": "demo", "seq": 1, "matchCycleId": 1,
  "inningsId": "de0f3630-1c89-41c0-aa23-6166008b5b16", "innings": 1,
  "over": 1, "ball": 1, "legalDelivery": true, "freeHit": false,
  "batter": "Aarav Sen", "bowler": "Finn Walker", "outcome": "DOUBLE",
  "runs": 2, "extras": 0, "wicket": false, "timestamp": "2026-12-23T08:55:24.225332Z",
  "scoreboard": {
    "inningsId": "de0f3630-1c89-41c0-aa23-6166008b5b16", "innings": 1,
    "battingTeam": "India", "bowlingTeam": "Australia",
    "runs": 2, "wickets": 0, "legalBalls": 1, "overs": "0.1", "extras": 0,
    "runRate": 12.0, "target": null, "requiredRunRate": null,
    "striker": {"id":1,"name":"Aarav Sen","runs":2,"balls":1,"fours":0,"sixes":0,"dismissed":false},
    "nonStriker": {"id":2,"name":"Kiran Dev","runs":0,"balls":0,"fours":0,"sixes":0,"dismissed":false},
    "bowler": {"id":18,"name":"Finn Walker","legalBalls":1,"runs":2,"wickets":0},
    "freeHit": false, "inningsComplete": false, "result": null
  }
}
```

**GET /api/matches/{id}/balls?since=seq** is public. Its sole response field is `balls`, an ascending array of the events above with optional [commentary](#ball-commentary) with seq strictly greater than the cursor, including previous cycles. The default cursor is zero. An up-to-date or ahead-of-stream cursor returns `{"balls":[]}`. Invalid, negative, empty or overflowing cursors return 400. Unknown match IDs return 404 for replay and authorized simulation. A full replay can be large. Save the last applied seq and resume from it.

The event's over (1–20) and ball (1–6) identify the next legal slot **before** the attempt. The feed displays over minus one followed by the ball number. Wides and no-balls reuse the slot, each with a distinct seq. Event runs are off the bat, extras are additional and the scoreboard includes both. Event freeHit describes the current delivery and scoreboard.freeHit describes the next. See [cricket rules and consistency](docs/ARCHITECTURE.md#scoring-and-state) for the outcome catalogue and limitations.

### Over predictions and leaderboard

Everyone can watch and see rankings. Sign in, choose a window under **Predict the over**, select a runs bucket and submit once. The default window is the first unstarted over of the active innings. During the first innings you can also choose over 1 of the chase. During the chase you can choose over 1 of the next match. The selector includes match cycle and innings. An innings break leaves just the upcoming opening over available. Play continues automatically.

```bash
base=http://127.0.0.1:8080/api/matches/demo
curl -fsS "$base/predictions"
curl -fsS "$base/leaderboard"
# Supply a valid signup or login token in FAN_TOKEN. Choose a currently open window.
curl -fsS -H "Authorization: Bearer $FAN_TOKEN" "$base/predictions"
curl -fsS -X POST "$base/predictions" -H "Authorization: Bearer $FAN_TOKEN" \
  -H 'Content-Type: application/json' -d '{"innings":1,"over":8,"bucket":"6-10"}'
```

**GET /api/matches/{id}/predictions** returns the open windows and, with a Bearer token, the caller's latest 20 predictions in descending match, innings and over order. Anonymous viewers receive an empty personal list. Each prediction has the same fields as the POST response.

```json
{"windows":[{"matchCycleId":3,"innings":1,"over":8},{"matchCycleId":3,"innings":2,"over":1}],"predictions":[]}
```

**POST /api/matches/{id}/predictions** requires a valid Bearer token. Send integer innings (1–2), integer over (1–20) and exactly one of `0-5`, `6-10`, `11+`. The server resolves the unique eligible window under lock. Include the optional positive integer `matchCycleId` from the window to guard against stale submissions. The dashboard always sends it. The three-field request alone cannot distinguish a delayed request from an identical slot in a later game.

Example HTTP 200 response

```json
{
  "id":"e7629009-7097-49ac-88ae-9328c1377420","matchId":"demo","matchCycleId":3,
  "innings":1,"over":8,"bucket":"6-10","actualBucket":null,"status":"PENDING",
  "points":0,"submittedAt":"2026-12-24T08:00:00Z","settledAt":null
}
```

A pick is final. The first attempt locks the over, even a wide or no-ball. After six legal balls the persisted team total including extras determines the bucket. An exact match earns 10 points, an adjacent bucket earns 3, and opposite extremes earn 0. A settled pick has status `SETTLED`, actualBucket and settledAt. At innings end, an incomplete over and all unplayed overs become `VOID` with zero points, null actualBucket and a settlement timestamp. A completed final over still scores.

**GET /api/matches/{id}/leaderboard** is public. It reads cumulative totals updated atomically for settled picks across all cycles of this public match. Ranks start at 1 in descending points, then descending correct count, then ascending internal user UUID. The UUID stays private. A Bearer token marks the caller's entry with `mine`. An empty board has `entries: []`. Display names are public.

```json
{"version":1,"entries":[{"rank":1,"name":"Cricket Fan","points":10,"settled":1,"correct":1,"mine":false}]}
```

Invalid input returns 400, missing required authentication or invalid tokens return 401, unknown matches return 404, and duplicate, locked, unavailable or stale requests return 409. Errors use the existing JSON format, for example `{"error":"Over locked or unavailable"}`.

### Fan chat and Gemini configuration

Viewing the match and chat history, signing in, predicting and following rankings work without AI credentials. To enable moderation, commentary and Q&A, configure the Spring Boot environment before starting the backend. The existing Bash and PowerShell setup loads these values from a private `.env` file.

| Setting | Default | Purpose |
| --- | --- | --- |
| GEMINI_API_KEY | empty | Backend-only Gemini API key. Create one in Google AI Studio for a project with API access. |
| GEMINI_MODEL | gemini-3.5-flash-lite | Model ID available to your project that supports structured JSON output. Omit the models/ prefix. |
| GEMINI_TIMEOUT_MS | 10000 | Total request deadline in milliseconds, from 100 to 15000. |

Keep the key out of Vite, URLs, git and logs. Restart Spring Boot after changing settings. Each admitted, valid submission sends the trimmed text to Google's Gemini API for moderation. Provider quotas, processing terms and charges may apply. Send only public content. The dashboard discloses moderation and displays the account's public name on accepted messages.

**POST /api/matches/{id}/chat** requires a Bearer token. Use a nonblank single-line string of up to 500 UTF-16 units. The server derives the sender from the verified account. A successful HTTP 200 response is the same message object sent over WebSocket.

```bash
chat=http://127.0.0.1:8080/api/matches/demo/chat
curl -i -X POST "$chat" -H "Authorization: Bearer $FAN_TOKEN" \
  -H 'Content-Type: application/json' -d '{"text":"What a catch!"}'
curl -fsS "$chat?limit=30"
curl -fsS "$chat?before=42&limit=20"
curl -fsS "$chat?after=42&limit=20"
```

```json
{"type":"chat","matchId":"demo","id":42,"name":"Cricket Fan","text":"What a catch!","timestamp":"2026-12-26T05:33:12.025Z"}
```

**GET /api/matches/{id}/chat** is public. It returns `{"messages":[],"hasMore":false}` for an empty chat. Messages always run oldest to newest. Without a cursor, the server returns the latest page. Use either `before` the first ID for older messages or `after` the last ID for missed messages. Both are exclusive, nonnegative integer cursors. Follow hasMore in the requested direction. The default page size is 30 and the allowed range is 1–100.

| HTTP | Chat behavior |
| --- | --- |
| 400 | Invalid text or pagination |
| 401 | Missing or invalid authentication for posting |
| 404 | Unknown match |
| 422 | Gemini blocked the message. Rephrase it. |
| 429 | Five attempts in the last ten seconds across matches. Wait for Retry-After seconds. |
| 503 | Missing key, provider error, timeout, unavailable capacity or invalid verdict. No message is saved. |

The server counts attempts before parsing or moderation. Rejected messages never enter chat history. An unavailable provider has no permissive fallback. The browser preserves drafts on error. Check chat before manually retrying an uncertain network result, since each new POST is a new submission.

### Ball commentary

Every new delivery has a factual **Fallback** line immediately, including during a provider delay. The backend asks Gemini to compose a single line from phrases derived exclusively from that delivery. Only a verified composition earns the **AI** label. The vocabulary is deliberately narrow. No inferred placement, technique, crowd reaction, external records or invented statistics are allowed.

REST ball history adds a nested field, for example `"commentary":{"source":"FALLBACK","text":"Four"}`. Historical deliveries from before V7 retain their original representation and the browser derives a fallback from their outcome. A separate WebSocket message updates the matching row by match and sequence.

```json
{"type":"commentary","matchId":"demo","seq":1,"source":"AI","text":"Four for Aarav Sen! India 4/0"}
```

A commentary sequence identifies an existing delivery. **Only a ball advances the replay cursor.** Lines can finish out of order. Reconnection refreshes AI lines for the newest 24 deliveries after ball replay. Use REST for older lines. Overlap is safe.

### Ask the Match

Sign in and ask in your own words. Gemini interprets one question of 1–200 UTF-16 units into up to three related queries. The server calculates each answer using the simulated game's stored deliveries. The public HTTP contract is unchanged. Send a single line and avoid private information.

```bash
curl -fsS -X POST http://127.0.0.1:8080/api/matches/demo/ask \
  -H "Authorization: Bearer $FAN_TOKEN" -H 'Content-Type: application/json' \
  -d '{"question":"How many wickets fell in the last over?"}'
```

For example, after a completed over with one wicket followed by the eighth delivery attempt, a response could be

```json
{"answer":"Match 1 · Innings 1 · Ball #8 — Over 1 · 1 down. Finn Walker (1)."}
```

| Combine these filters | Example questions |
| --- | --- |
| Rankings and occurrences | Who took the most wickets? Who cleared the ropes last? |
| Player or team, batting or bowling | How fast is Aarav Sen scoring? How many dots has Walker bowled? |
| Phase or inclusive over range | How many did India make in the powerplay? Any boundaries or extras in overs 3 through 5? |
| Current players | What's the striker's strike rate? How many runs has the current bowler conceded? |
| Game and innings | How many sixes were hit in the second innings of match 1? Who won the previous game? |
| Chase and comparison | What do they need to win? How do the two sides compare at the same stage? |

Requests can cover scores, runs, wickets, legal balls, balls faced, dots, singles, doubles, triples, fours, sixes, boundaries, extras and their types, scoring rates, strike rate, economy, the target, runs needed and the result. The examples illustrate combinations. There are no required question patterns. For multiple facts the single `answer` string contains newline-separated responses.

**Scope.** The default is the current simulated game and latest innings. Naming a team or player can select their batting or bowling innings. You can specify the first, second or both innings, the preceding game, or a stored match cycle by number. The last over means the last completed over. Overs start at 1, the powerplay covers overs 1–6 and partial windows are labeled. A dot is a legal delivery yielding no team runs, including a scoreless wicket. A comparison stops both teams at the same number of legal balls. Ball # is the persistent delivery sequence at the snapshot. Deliveries committed during model interpretation cannot change that snapshot.

**Clarification and limits.** Names are resolved against the fictional squads. A unique surname, team abbreviation or small misspelling may work. If multiple players match, the service asks for clarification. Submit a new, self-contained question with the full name. No chat history is sent. Facts that do not yet exist, such as an unstarted chase or an over in the future, return an unavailable answer. External records, speculative outcomes, unsafe instructions and unsupported metrics receive a refusal. Clarifications, refusals and missing facts use HTTP 200 and the same `answer` field. Gemini can misinterpret a question or miss a qualifier. Check the scope in the answer and rephrase if needed.

Invalid input returns 400, missing authentication 401 and unknown match 404. PostgreSQL permits one valid request per account every three seconds, returning 429 with Retry-After on contention. Missing credentials, capacity, quota, invalid model output and provider timeouts return 503. One question consumes at most one Gemini request regardless of how many facts it requests.

### Gemini budgets and coverage

The default adapter uses [generateContent](https://ai.google.dev/api/generate-content) with a separate system instruction and schema-constrained JSON. Set the backend key, model and deadline above, then restart the backend. An existing .env overrides defaults, so update GEMINI_MODEL and GEMINI_TIMEOUT_MS there too. Never enter credentials in a question. The question text goes to Gemini for interpretation after local safety checks, without account details. Commentary receives only derived delivery facts.

| Feature | Requests per calendar minute | Requests per UTC day |
| --- | --- | --- |
| Commentary | GEMINI_COMMENTARY_RPM=30 | GEMINI_COMMENTARY_DAILY=100 |
| Q&A | GEMINI_ASK_RPM=10 | GEMINI_ASK_DAILY=100 |
| Chat moderation | GEMINI_CHAT_RPM=30 | GEMINI_CHAT_DAILY=500 |

These conservative application ceilings reserve independent capacity. Zero closes a feature's AI budget. Set their sum below the project's actual [rate limits](https://ai.google.dev/gemini-api/docs/rate-limits), accounting for other consumers, token limits and different reset times. A provider 429 pauses calls on that instance for Retry-After seconds or 60 seconds by default. Quota pressure never slows or pauses simulation.

At 2.5 seconds per ball, full coverage needs about **24 calls per minute and 34,560 per day** plus manual deliveries, restarts and other features. The default commentary budget allows at most 100 attempts per UTC day (about four minutes of uninterrupted play). Every subsequent ball still has a factual line. For continuous AI attempts, provision sufficient project quota and set GEMINI_COMMENTARY_DAILY to at least 34560 with headroom. Every-ball AI output is conditional on quota, availability, deadlines and validation. Estimate cost by multiplying daily calls by average billed input and output tokens and applying the [model's current token prices](https://ai.google.dev/gemini-api/docs/pricing). Include thinking tokens where billed. Do not assume free-tier coverage.

### Live WebSocket API

Open `/ws?matchId=demo&since=102` to receive sequence 103 onward once 102 exists. Use zero to start at the beginning. This is an anonymous, read-only native WebSocket. Never include credentials. Each ball frame is **one complete JSON object** identical to the [ball example above](#match-api), including its scoreboard. There is no array wrapper or subscription message.

A separate `{"type":"leaderboard","matchId":"demo","version":1}` message signals a committed rankings change. It has no ball sequence. Fetch the latest standings and personal predictions on this signal and on reconnect. Intermediate versions can coalesce. Only ball frames participate in ordered replay.

Chat frames use `type="chat"` and a separate per-match `id`. They have no `seq`. Subscribe first, then fetch chat history. Merge by ID and use the last contiguous chat ID with `after` on reconnect. Ball replay is unchanged. WebSocket clients remain read-only.

Try this in the dashboard browser console. Close the test viewer with `viewer.close()`.

```js
const url = new URL('/ws?matchId=demo&since=0', location.origin)
url.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:'
const viewer = new WebSocket(url)
viewer.onmessage = ({ data }) => console.log(JSON.parse(data))
```

- Supply exactly one matchId (1–64 ASCII letters, digits, underscores or hyphens) and one since (1–19 decimal digits, nonnegative signed BIGINT no greater than the committed head). Missing, extra, repeated, malformed or ahead-of-stream parameters return HTTP 400. Unknown matches return 404. Disallowed browser origins return 403. Native clients may omit Origin.
- Serve production traffic through HTTPS/WSS. Forward upgrades and preserve the public host and scheme or explicitly allow the public browser origin. Set the proxy idle timeout above the heartbeat interval. Browsers respond automatically to protocol pings. Application text or binary input is rejected (1008, or 1009 for oversized frames).
- On disconnect, resume from the last **applied** sequence. The server closes overloaded viewers with 1013 when possible. A transport failure may appear as an abnormal closure. The dashboard shows **Offline** or **Reconnecting**, preserves the last score and backs off with jitter. A sequence gap triggers REST recovery before resubscription. Healthy connections need no REST polling.

### Reproduce the local latency and replay checks

Start PostgreSQL and Spring Boot with the default simulator interval. From the repository root on the same host, run the dependency-free Node.js 24 script.

```bash
node tests/load/realtime.mjs http://127.0.0.1:8080
```

### Production stack results

The [production test procedure](docs/PRODUCTION.md#disposable-production-checks) exercises the Nginx TLS endpoint, Spring Boot runtime container and persistent PostgreSQL 17 on one host. Both runs measured 50 simultaneous WSS clients over 20 deliveries each. The local Docker builder ran out of storage with the VFS driver. These runtime images used the host-verified Maven JAR and Vite output as the build stage inputs. The production CI job builds both Dockerfiles from source.

| Workload | Ball sequences | Receipts | p50 | p95 | p99 | Max | Above 1 s |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| No Gemini key, factual commentary | 58–77 | 1,000 | 59 ms | 160 ms | 200 ms | 206 ms | 0 |
| Delayed Gemini test double, Q&A, chat and settlements | 104–123 | 1,000 | 41 ms | 123 ms | 133 ms | 133 ms | 0 |

All 50 clients reconnected in each run, replaying 150 missing receipts per run with zero gaps or duplicates. In the second run a test-only Spring fixture mounted outside the image supplied a loopback HTTP provider with 3.1-second commentary delays. All viewers received every measured commentary upgrade plus chat and leaderboard updates. These are individual local observations. Neither run measures public network latency or live Gemini quality.

The production smoke check verified retained predictions and sequence progress across backend replacement. Chromium checks covered keyboard signup, dialog focus, offline recovery and layouts at 320, 390, 875 and 1360 pixels. axe-core 4.14.1 found no violations in the final anonymous, login, signup and signed-in views tested. Automated checks cannot certify full accessibility.

### Load test details and earlier baselines

The script opens 50 clients, reads the committed head after all upgrades and measures the next 20 deliveries. Latency is Node receipt time minus the persisted ball timestamp, which PostgreSQL supplies before the scoring commit. Keep clocks synchronized. Percentiles use nearest rank. The script then disconnects everyone for at least three deliveries, resumes each cursor and checks replay through a new live delivery. Sequence errors, unexpected disconnects, timeout or any live latency above 1,000 ms fail the run.

For a Phase 5 regression check, sign in and submit a next-over prediction during play. Start the command below before settlement. It also fails if any of the 50 clients misses a leaderboard notification during the live window. Use a fresh simulation early in the first innings to avoid an innings-ending void. The script leaves account creation and submission to the tester.

```bash
node tests/load/realtime.mjs http://127.0.0.1:8080 --expect-leaderboard
```

For a chat regression, use `node tests/load/realtime.mjs http://127.0.0.1:8080 --expect-chat`. After the script prints the measurement range, send an accepted message from another signed-in client. The flag requires each of the 50 viewers to receive chat, checks independent IDs and keeps all ball latency and reconnect assertions.

For a Phase 7 test add `--expect-commentary` to require verified AI frames at every viewer for all 20 measured deliveries. Use an isolated test database and sufficient budget. The flag validates commentary against existing ball cursors. With no provider, omit this flag to exercise the fallback path. The automated backend tests use deterministic mocks and need no cloud credentials.

In a local Phase 4 run with the packaged Spring Boot JAR, Docker PostgreSQL and Node 24 on one host, all 50 clients received sequences 159–178. All 50 then replayed 179–181 (150 receipts) and received live sequence 182. No gaps or duplicates were detected.

| Live receipts | p50 | p95 | p99 | Maximum | Over 1 second |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 51 ms | 300 ms | 307 ms | 313 ms | 0 |

Phase 5 repeated this test on a single host with real settlements. Both runs delivered all 1,000 measured balls and replayed 150 missed receipts with zero gaps or duplicates. The first run overlapped browser verification. The repeat explicitly required a leaderboard update at every client, and all 50 received one.

| Phase 5 live sequences | p50 | p95 | p99 | Maximum | Over 1 second |
| --- | ---: | ---: | ---: | ---: | ---: |
| 3–22 | 66 ms | 150 ms | 533 ms | 533 ms | 0 |
| 35–54 | 50 ms | 106 ms | 145 ms | 145 ms | 0 |

Phase 6 ran with PostgreSQL, a deterministic test provider and active browser chat. All 50 viewers received chat and every ball from 5 through 24. Across 1,000 live receipts, p50 was 41 ms, p95 was 102 ms, p99 was 116 ms and the maximum was 117 ms. None exceeded one second. All 50 reconnected, replayed 25–27 (150 receipts) and resumed at 28 without missing or duplicate deliveries.

Phase 7 ran the same test with `--expect-commentary --expect-chat`, PostgreSQL 17, active browser chat and Q&A. A loopback HTTP test double returned Gemini-shaped JSON with a 3.1-second commentary delay, exceeding the 2.5-second ball interval. All 50 clients received sequences 5–24, all 20 corresponding commentary updates and chat. For 1,000 live receipts, p50 was 35 ms, p95 was 190 ms, p99 was 292 ms and the maximum was 297 ms. None exceeded one second. All clients reconnected, replayed 150 missed receipts and resumed live at sequence 29 with no gaps or duplicates. This measures application behavior under a simulated provider workload. Genuine Gemini generation quality and throughput remain unverified here.

The flexible Q&A regression used PostgreSQL 17, the delayed Gemini HTTP test double and all three flags (`--expect-commentary --expect-chat --expect-leaderboard`). Fans submitted predictions, chatted and asked questions in Chromium. All 50 clients received balls 4–23 and the corresponding commentary, chat and leaderboard updates. For 1,000 ball receipts, p50 was 59 ms, p95 was 206 ms, p99 was 254 ms and the maximum was 256 ms. None exceeded one second. All 50 reconnected, replayed 150 missed deliveries in total and resumed live by sequence 28 with no gaps or duplicates.

These measurements apply only to local runs. Public network latency and multi-instance performance remain unverified.

## Authentication

Select **Create account** or **Sign in** on the landing page. The React session lives only in memory. Refreshing or closing the page requires signing in again. **Log out** clears the local session. An issued token remains usable until expiry unless the account is removed or the signing key changes.

Both endpoints accept JSON. The following Bash examples send a disposable local password via standard input and display only the user object. They use OpenSSL, curl and jq. Choose a fresh email for another run.

```bash
password=$(openssl rand -hex 18)
printf '{"email":"fan@example.com","password":"%s","name":"Cricket Fan"}' "$password" |
  curl -fsS -H 'Content-Type: application/json' --data-binary @- http://127.0.0.1:8080/api/auth/signup | jq .user
printf '{"email":"fan@example.com","password":"%s"}' "$password" |
  curl -fsS -H 'Content-Type: application/json' --data-binary @- http://127.0.0.1:8080/api/auth/login | jq .user
unset password
```

Successful responses use HTTP 200 and the same shape.

```json
{
  "token": "<signed JWT>",
  "user": {
    "id": "<uuid>",
    "email": "fan@example.com",
    "name": "Cricket Fan",
    "role": "FAN"
  }
}
```

Signup requires a nonblank name up to 100 characters, a valid email up to 254 characters and a nonblank password of at least eight characters and at most 72 UTF-8 bytes. Email addresses are trimmed and lowercased. Public registration always creates a FAN.

Send `Authorization: Bearer <token>` on protected requests over HTTPS outside local development. Only administrators can simulate deliveries manually. Prediction and chat submissions require a signed-in account.

| HTTP | JSON error meaning |
| --- | --- |
| 400 | Invalid payload or validation error |
| 401 | Invalid credentials, missing or rejected Bearer token |
| 403 | Insufficient permission |
| 409 | Email already registered |

For example, incorrect credentials return `{"error":"Invalid email or password"}`.

## Build and test

```bash
(cd backend && ./mvnw clean verify)
(cd frontend && npm ci && npm test && npm run build)
```

The full Maven suite requires Docker for PostgreSQL Testcontainers. It generates its own test key and runs Flyway on an isolated database. The MockMvc health slice and token unit tests can run separately without Docker via `./mvnw -Dtest=HealthControllerTest,TokensTest test`. Vitest covers connection health, authentication, score rendering, replay and reconnects. The builds produce an executable JAR in backend/target and static assets in frontend/dist. To check the packaged application, stop the development backend and run `java -jar backend/target/live-0.1.0-SNAPSHOT.jar` from the root with the same exported database settings and PostgreSQL running.

See the [architecture](docs/ARCHITECTURE.md) for current and planned components and [AGENTS.md](AGENTS.md) for the full API contract and engineering guidelines.

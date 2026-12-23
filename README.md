# Krikbuzz Live

Krikbuzz Live is an AI-powered real-time cricket match centre in development. Phase 2 adds fan signup, login, stateless JWT authorization and optional administrator provisioning to the Spring Boot API and React landing page. Live scores, predictions, chat and AI are planned in the [roadmap](docs/ROADMAP.md).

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

Flyway creates the application schema at startup. Existing Phase 1 databases upgrade automatically. The PostgreSQL image applies initial credentials only on first creation of the data volume. If credentials change later, update the database role too. Redis is local development infrastructure for a future phase.

**3. Check the API and start the frontend** in another terminal.

```bash
curl -fsS http://127.0.0.1:8080/api/health
cd frontend
npm ci
npm run dev
```

Expect `{"status":"ok"}`. Open [localhost:5173](http://localhost:5173) or the URL shown by Vite. The page should display **Backend connected**. If unavailable, check the Spring Boot logs and `docker compose ps`, then use the refresh button. Vite proxies /api to port 8080.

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

Send `Authorization: Bearer <token>` on protected requests over HTTPS outside local development. Match actions are reserved in security rules and exercised by test-only controllers. Their production handlers arrive in later phases.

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

The full Maven suite requires Docker for PostgreSQL Testcontainers. It generates its own test key and runs Flyway on an isolated database. The MockMvc health slice and token unit tests can run separately without Docker via `./mvnw -Dtest=HealthControllerTest,TokensTest test`. Vitest covers backend reachability, account forms, login errors and logout. The builds produce an executable JAR in backend/target and static assets in frontend/dist. To check the packaged application, stop the development backend and run `java -jar backend/target/live-0.1.0-SNAPSHOT.jar` from the root with the same exported database settings and PostgreSQL running.

See the [architecture](docs/ARCHITECTURE.md) for current and planned components and [AGENTS.md](AGENTS.md) for the full API contract and engineering guidelines.

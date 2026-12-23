# Krikbuzz Live

Krikbuzz Live is an AI-powered real-time cricket match centre in development. Phase 1 provides a Spring Boot health API, a mobile-first React connection page and local PostgreSQL and Redis services. Live scores, accounts, predictions, chat and AI are planned in the [roadmap](docs/ROADMAP.md).

## Prerequisites

- JDK 21 with javac on PATH. Maven Wrapper downloads Maven 3.9.11.
- Node.js 22.13+ on the 22.x line or Node.js 24 LTS with npm.
- Docker with Compose v2 supporting --wait.
- A Bash-compatible shell for the commands below. Start each terminal at the repository root. First-time setup requires network access.

## Run locally

**1. Configure the database.** Copy the template once.

```bash
cp .env.example .env
```

Edit .env and fill in POSTGRES_USER and POSTGRES_PASSWORD. Use a local username starting with a letter and a long random password. Stick to letters and digits so the file works with both Bash and Compose. For example, generate a password with `openssl rand -hex 24`. Keep .env private. Change POSTGRES_PORT or REDIS_PORT if 5432 or 6379 is busy.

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

Flyway creates the application schema at startup. Use a fresh local database. The PostgreSQL image applies initial credentials only on first creation of the data volume. If credentials change later, update the database role too. Redis is local development infrastructure for a future phase.

**3. Check the API and start the frontend** in another terminal.

```bash
curl -fsS http://127.0.0.1:8080/api/health
cd frontend
npm ci
npm run dev
```

Expect `{"status":"ok"}`. Open [localhost:5173](http://localhost:5173) or the URL shown by Vite. The page should display **Backend connected**. If unavailable, check the Spring Boot logs and `docker compose ps`, then use the refresh button. Vite proxies /api to port 8080.

**4. Stop local services.** Press Ctrl+C in both application terminals, then run `docker compose down` from the root. The database volume persists.

## Build and test

```bash
(cd backend && ./mvnw clean verify)
(cd frontend && npm ci && npm test && npm run build)
```

The MockMvc health test runs without Docker. Vitest exercises the connection check. The builds produce an executable JAR in backend/target and static assets in frontend/dist. To check the packaged application, stop the development backend and run `java -jar backend/target/live-0.1.0-SNAPSHOT.jar` from the root with the same exported database settings and PostgreSQL running.

See the [architecture](docs/ARCHITECTURE.md) for current and planned components and [AGENTS.md](AGENTS.md) for the full API contract and engineering guidelines.

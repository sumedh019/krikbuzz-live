# Single-host production guide

This is a self-hosting recipe. There is no public demo URL associated with these checks. The simulator needs an always-on host. A sleeping free tier, ephemeral disk or request-only function will interrupt the game.

## Hosting and capacity

- Start with Linux, 2 vCPU, 4 GiB RAM, at least 30 GiB of expandable SSD space, Docker Engine with BuildKit and recent Compose v2 (2.40 or later). Allow additional build workspace or build on a separate runner. Prefer overlay storage. Docker's VFS driver copies whole layers and needs considerably more disk.
- Run one Spring Boot instance and Nginx on the same private Docker network as PostgreSQL 17. The backend has a 1 GiB container limit and a JVM heap target of 60% of that limit. Nginx has a 128 MiB limit. Verify cgroup enforcement on the actual host. Allow memory for PostgreSQL, the OS and filesystem cache. During a local 50-viewer check the JVM process used about 348 MiB RSS. This is a sample, not a peak sizing guarantee.
- At 2.5 seconds per attempt, plan for roughly 34,560 deliveries per day. At about 1.25 KB per sampled JSONB event, that is 43 MB/day for the event column alone. Start budgeting 0.1–0.2 GB/day for stored match data and indexes, then measure. Provision WAL, backups, logs, accounts, chat and predictions separately. Disk growth depends on traffic. Alert at 70% and 85% disk use and monitor days of remaining capacity.
- Public traffic needs inbound TCP 443 and DNS pointing at the host. Allow outbound DNS, time sync and HTTPS for Gemini if enabled. Keep PostgreSQL and the JVM private. Use a host with WebSocket support, idle timeouts above the heartbeat interval, adequate file descriptors and synchronized clocks. The current hub admits up to 128 sockets per process. See [scaling limits](ARCHITECTURE.md).
- The [Gemini budgets](../README.md#gemini-budgets-and-coverage) default to 100 commentary attempts/day. Continuous play alone needs about 24 requests/minute and 34,560/day. Add headroom for other consumers, interactive Q&A, moderation, token limits and prices. Confirm model availability and billing limits before setting a key. No key is required for the scoreboard. Chat fails closed, supported questions return 503 and commentary uses labeled factual fallback.

## Configure a new instance

1. Check out a reviewed commit. Record that SHA, the base image digests and final image IDs with your release. Build and scan on a trusted builder. Rebuild for patched base images. No registry or paid provisioning is required by this repository.
2. Create a dedicated environment file outside the repository, readable only by the operator (mode 600). Start from [.env.example](../.env.example). Use a fresh shell so exported development variables do not override it. Set POSTGRES_DB and a new POSTGRES_USER such as krikbuzz (never postgres). Generate independent POSTGRES_PASSWORD and DB_BOOTSTRAP_PASSWORD values with `openssl rand -hex 32` and JWT_SECRET with `openssl rand -base64 32`. Keep the key stable across restarts. Optional ADMIN_* values are for first boot only. Supply all three, verify login, then clear them and recreate the backend. Removing these variables leaves the existing account intact.
3. Set TLS_DIR to an absolute directory containing a valid PEM certificate chain named fullchain.pem and its matching privkey.pem. Use a certificate for the actual hostname. Supply regular files or resolved copies rather than dangling renewal symlinks. Protect the directory and grant read access to the container's nginx user, accounting for user namespace mapping. Never commit keys. Renew before expiration and recreate the frontend to remount replaced files.
4. The default listener binds to 127.0.0.1 on port 8443. Keep it private for preflight checks. For an approved public launch set HTTPS_BIND to the public interface or 0.0.0.0 and HTTPS_PORT to 443. Rootless hosts may need host-managed port forwarding from 443 to an unprivileged port. Only HTTPS is served. There is no port 80 redirect or automatic certificate issuance.
5. Keep SIMULATION_INTERVAL_MS at 2500. Production Compose always enables simulation. The default stack initializes one durable PostgreSQL volume. Its first-boot script uses the separate postgres administrator to create a restricted login with schema creation privileges for Flyway. The application never receives the bootstrap password. A pre-existing volume skips initialization. Changing an environment value alone cannot rotate a database password.

Run from the repository root with an isolated environment file. Avoid printing expanded Compose configuration, inspecting container environments in shared logs or running with shell tracing.

```sh
export COMPOSE_FILE=compose.production.yaml
export COMPOSE_ENV_FILES=/secure/krikbuzz/production.env
docker compose config --quiet
docker compose build --pull
docker compose up -d --wait --wait-timeout 180
docker compose ps
docker compose exec -T backend wget -Y off -qO- http://127.0.0.1:8080/internal/ready
```

For an existing managed PostgreSQL service, run the same backend image on a private network with the production profile, POSTGRES_USER and POSTGRES_PASSWORD and set SPRING_DATASOURCE_URL to a JDBC URL with `sslmode=verify-full` and `sslrootcert` pointing to the mounted provider CA. Give the migration role CREATE on the database and USAGE/CREATE on public, plus ownership of existing application objects. Omit the bundled Postgres service and its dependency for that topology. Never put credentials in a URL. The bundled database assumes an isolated, trusted single host, with private bridge transport. It does not provide managed failover or disk encryption.

## Release checks and diagnostics

- Check `curl -fsS https://YOUR_HOST/api/health` for exactly `{"status":"ok"}`. This checks HTTP liveness. The backend Docker check also joins the demo head to its persisted delivery. It returns 503 on database failure, missing data or a delivery at least 15 seconds old. A production response includes last_seq, cycle_id, age_seconds and dispatch_lag. Nginx denies public access to /internal/. Its own health check reads the built index on a loopback-only listener. Docker marks unhealthy containers but restart policies only restart exited processes. Alert on unhealthy status, stale sequence, sustained dispatch lag and elevated 5xx or 429 rates.
- Open the real hostname in a browser. Confirm the certificate, sign in, see the **Live** badge and check for a 101 upgrade to the same host over WSS. Verify sequence growth, disconnect and resume. Exercise one full prediction over. With a configured key, verify an accepted chat, an abusive 422, an AI commentary upgrade and a grounded answer against the scorecard. Verify the actual public path separately before claiming latency or availability.
- Run `docker compose logs --since=10m backend frontend`. The JVM emits ECS JSON. Nginx logs route classes, status, elapsed time and bytes without query strings, credentials, IP addresses or bodies. Local Docker logs rotate at 10 MB with three files per service. Protect all logs and Docker access, including PostgreSQL error logs. Route logs to a restricted collector in long-running deployments. Keep SQL bind logging off.
- If the simulator stalls, check readiness, disk use, database health, lock waits, connection exhaustion and migration failures. If the score works but AI does not, check the key, provider quota and local counters. The following read-only checks assume the bundled database.

```sh
docker compose exec -T postgres sh -c 'psql -U postgres -d "$POSTGRES_DB"' <<'SQL'
SELECT version, success FROM public.flyway_schema_history ORDER BY installed_rank;
SELECT id, cycle_id, last_seq, next_due_at FROM krikbuzz.matches;
SELECT feature, minute_start, minute_count, day_start, day_count FROM krikbuzz.ai_usage;
SELECT pg_size_pretty(pg_database_size(current_database()));
SELECT relname, pg_size_pretty(pg_total_relation_size(relid)), n_dead_tup, last_autovacuum
FROM pg_stat_user_tables ORDER BY pg_total_relation_size(relid) DESC LIMIT 10;
SQL
```

## Persistence, upgrades and recovery

Keep the Compose project name and pgdata volume stable. Stop the stack with `docker compose down` without volume deletion. Restarting resumes the stored match and next sequence. A downtime gap does not create backdated deliveries. Store encrypted backups off-host, enable point-in-time recovery where available and practice restoring to a separate empty instance. Before an upgrade, stop writers and take a consistent backup. Example for the bundled database with a private backup directory and a unique output name

```sh
umask 077
docker compose stop frontend backend
docker compose exec -T postgres sh -c 'pg_dump -U postgres -d "$POSTGRES_DB" -Fc' > "/secure/backups/krikbuzz-$(date -u +%Y%m%dT%H%M%SZ).dump"
```

Restore with `pg_restore --exit-on-error --no-owner` as the application role on a newly initialized database before the backend starts. Check migration history, compare last_seq to max(seq) and confirm ordered replay before admitting viewers. Never point a new install at an empty volume by accident. Restoring stale data can reuse previously published sequences. Recover WAL through the last acknowledged delivery before reopening the same public match.

V8 backfills cumulative fan totals once. Stop older writers before migration because they cannot update the new totals. Allow upgrade time proportional to settled predictions. Use a compatible forward fix or restore a matched application and database backup before reopening writes. Never edit applied migrations. Keep autovacuum enabled. Old deliveries remain queryable with no silent retention cutoff. Expand storage ahead of growth. Any future partitioning or archive must still serve every sequence through both replay paths.

## Disposable production checks

Run only on an isolated test host in a clean shell with Node 24, OpenSSL and Docker. The smoke test creates accounts and picks, uses a self-signed loopback certificate, intentionally omits Gemini, and replaces the backend container. Use a fresh project and private test directory. Never run the destructive cleanup on a real instance.

```sh
export COMPOSE_FILE=compose.production.yaml COMPOSE_PROJECT_NAME=kb8test
test_root=$(mktemp -d)
sh tests/production/local-env.sh "$test_root/local"
export COMPOSE_ENV_FILES="$test_root/local/.env"
export NODE_EXTRA_CA_CERTS="$test_root/local/fullchain.pem"
docker compose up -d --build --wait --wait-timeout 180
node --env-file="$COMPOSE_ENV_FILES" tests/production/smoke.mjs
node tests/load/realtime.mjs https://127.0.0.1:18443
# Only for this disposable kb8test project
docker compose down --volumes
```

Destroy the temporary credentials and test certificate when done. The CI production job uses the same procedure. API integration tests use deterministic Gemini responses for successful moderation, blocked messages, commentary and grounded answers. The no-key container test covers refusal and unavailable behavior. Those checks cannot establish real provider availability.

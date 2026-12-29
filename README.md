# Anvaya

Anvaya is a collection-management application for reusable participant rosters, individual full-payment obligations, private guest links, simulated payments, external payment recording, reconciliation and reminder preparation.

Independent tuition teachers, trip organizers and other small-group collectors can reuse rosters, issue a collection with fixed full-payment obligations and see exactly who still owes money. Anvaya helps match payments, correct external receipts and prepare individual reminders.

**Simulation only.** Anvaya does not transfer any real money. It simulates payment outcomes and records payments received externally. Guests use private links without needing accounts.

## Try the runnable release

Install Docker Engine/Desktop with Compose v2, Git and OpenSSL. From a fresh checkout and shell without development configuration overrides, create a separate external configuration directory and isolated named Compose project. Choose a free loopback port (8080 below). The helper creates unique fictional credentials and a keyring; keep the directory to restart the same database.

```sh
release/provision.sh "$HOME/anvaya-review-release" 8080
release_compose() {
  docker compose --env-file "$HOME/anvaya-review-release/release.env" \
    -p anvaya-review-release -f compose.release.yaml -f compose.release.local.yaml "$@"
}
release_compose up --build -d --wait --wait-timeout 240
release_compose exec -T app curl -fsS http://127.0.0.1:8081/actuator/health
```

Open [http://127.0.0.1:8080](http://127.0.0.1:8080), create an account with a fictional email and strong password, and sign in. Create a participant, add them to a group, create a collection, review and activate it, then copy its private payment link. Open the link in a separate browser window and use **Start simulated payment**. Refresh the collector's financial details after the outcome. The packaged React interface and API use the same origin.

`release_compose stop` stops services while preserving the named database volume; `release_compose up -d --wait --no-build` starts them again. Retain the generated credentials and keyring. The release project is independent of the developer Compose project below. See [release operations](release/README.md) for the production configuration, operational procedures, and verification boundaries.

### Fictional deterministic demonstration

Use a separate fresh directory, distinct project and port to avoid affecting any prior data.

```sh
release/provision.sh "$HOME/anvaya-review-demo" 8082
demo_compose() {
  docker compose --env-file "$HOME/anvaya-review-demo/release.env" \
    -p anvaya-review-demo -f compose.release.yaml -f compose.release.local.yaml \
    -f compose.release.demo.yaml "$@"
}
ANVAYA_DEMO_SEED=true demo_compose up --build -d --wait --wait-timeout 240
# Read only the fictional demo password in your own terminal.
sed -n 's/^ANVAYA_DEMO_PASSWORD=//p' "$HOME/anvaya-review-demo/release.env"
```

Open [http://127.0.0.1:8082](http://127.0.0.1:8082). Sign in as `simulation-demo@example.test` using the generated password. Open **Collections → Simulation demonstration**.

1. View **Successful Payment**, copy its payment link, open it in a separate window and start a simulated payment. Wait for success.
2. View **Failure Retry**, copy its payment link, open it and start a simulated payment. Wait for the failed outcome, then deliberately retry and wait for success.
3. Refresh financial details in the collector window. Inspect attempt and delivery history and return to obligations to see 100% completion.
4. Create and activate a fresh collection using the same fictional roster. Open an unpaid obligation, record a fictional cash payment received externally, inspect its receipt and reverse it with a correction reason. The original receipt remains in history and the outstanding amount returns.
5. On an outstanding eligible obligation, preview and copy an individual reminder. No message is sent automatically.

After successful seed initialization, run `demo_compose up -d --wait --no-build` without the seed override to install the normal restart configuration. Use `demo_compose stop` and `demo_compose up -d --wait --no-build` for subsequent sessions. Keep the external configuration and volume. To repeat the deterministic payment sequence, create a new collection titled **Simulation demonstration** with the same roster. The production profile disables the demo policy and seed.

## Architecture and acceptance

```mermaid
flowchart LR
  C[Collector browser] --> A[Spring Boot + React static assets]
  G[Guest browser] --> A
  A --> M[Eight business capability modules]
  M --> P[(PostgreSQL)]
  W[Durable simulation worker and timeout sweeper] --> M
  W --> P
```

One modular monolith coordinates reviewed activation, private links, full-payment acceptance, manual correction, reconciliation and reminders. PostgreSQL transactions and durable asynchronous processing preserve financial history, deadlines, idempotency and exact money arithmetic.

IMP-017 local acceptance recorded **59/59 P0 requirements, 9/9 user journeys, 38/38 API operations, 46/46 DB scenarios and 37/37 P0 API/security scenarios**. The isolated workload used 100 participants, 12 cycles, five concurrent clients and 204/204 interactive requests within two seconds (median 8.69 ms, p95 29.94 ms). This is macOS arm64 loopback with Docker PostgreSQL, and the setup used an isolated raised collector admission budget. Representative deployment performance remains to be measured. The durable worker process-kill recovery was executed in IMP-015; the corrected IMP-017 CI was reported passed by the product owner. [Acceptance evidence](evidence/implement/IMP-017.md) · [Workload measurements](evidence/test/IMP-017-workload.md) · [Lifecycle evidence index](evidence/README.md) · [IMP-018 release evidence](evidence/implement/IMP-018.md).

Approved specifications: [Product requirements](docs/requirements/product-requirements.md), [architecture](docs/architecture/high-level-architecture.md), [domain and database](docs/architecture/domain-model-and-database-design.md), [API and security](docs/architecture/api-contracts-and-security-design.md), [OpenAPI](docs/architecture/openapi.yaml), [implementation plan](docs/planning/implementation-plan.md).

Known deferred scope includes real payments, automatic messaging, partial payments, multi-collector organizations, automated backup recovery and high availability. Public hosting and release publication require separate authorization. See [release notes](release/0.1.0.md).

## Technology and prerequisites

- Java 21 LTS (CI uses Temurin 21.0.13.1+2; local inspection found OpenJDK 21.0.1, which should be upgraded to a patched distribution). Maven 3.9.11 via Maven Wrapper 3.3.4, with a distribution checksum.
- Spring Boot 3.5.16 manages Spring Framework/MVC 6.2.19, Spring Security 6.5.11, Spring Data JPA 3.5.13, Liquibase 4.31.1, JDBC 42.7.11, Micrometer 1.15.12, JUnit 5.12.2 and Testcontainers 1.21.4. ArchUnit 1.4.1 checks package boundaries.
- PostgreSQL 17.12 (official `postgres:17.12-bookworm` image, Linux amd64 and arm64). Install and start a Docker Engine/Desktop with Compose v2 supporting `up --wait` (CI pins 2.40.3). Local verification completed with Docker Desktop 4.103.0, Engine 29.10.2 and Compose v5.8.1.
- Node.js 24.21.0 and npm 11.19.0; React 19.3.1, TypeScript 6.0.3, Vite 8.4.5, ESLint 10.17.0, typescript-eslint 8.77.0, Playwright 1.66.1. Install these via your preferred Node version manager and npm. Frontend dependencies are exact and resolved by `package-lock.json`.
- Git, a terminal and Playwright-managed Chromium. On Linux CI, install Chromium with its system dependencies using `npx playwright install --with-deps chromium`.

Spring Boot's managed dependency set and the Node 24 LTS line minimize independent compatibility decisions. PostgreSQL 17 is supported through November 2029. Vite 8 supports Node 24. CI actions are pinned to commit SHAs on Ubuntu 24.04. The local Docker host version depends on the installed supported runtime.

## Repository structure

- `backend/` — Java application, Maven wrappers, configuration, changelog and backend tests.
- `backend/src/main/java/com/anvaya/` — eight capability packages (`identity`, `participants`, `collections`, `obligations`, `links`, `simulation`, `reconciliation`, `reminders`) plus `config`. Public module interfaces live in `api` subpackages and private implementation in `internal`; application orchestration coordinates capability modules.
- `frontend/` — React shell, npm lockfile, Vite proxy, TypeScript/ESLint and Playwright tests.
- `compose.yaml` and `.env.example` — local PostgreSQL and development configuration.
- `.github/workflows/verify.yml` — CI build and verification.
- `docs/`, `evidence/` — approved specifications and implementation evidence.

## Local startup

Run these commands from the repository root unless indicated otherwise. On macOS with a JDK installed, use `export JAVA_HOME=$(/usr/libexec/java_home -v 21)` if necessary. Check `java -version`, `node --version`, `npm --version`, `docker version` and `docker compose version`.

If Docker Desktop is installed on macOS but the CLI is missing from PATH, add `export PATH="/Applications/Docker.app/Contents/Resources/bin:/Applications/Docker.app/Contents/Resources/cli-plugins:$PATH"`. If the default socket `/var/run/docker.sock` is absent, set `export DOCKER_HOST="unix://$HOME/.docker/run/docker.sock"` before Maven integration tests.

Start PostgreSQL (the example contains fictional local defaults only). The database listens on loopback and stores data in a named volume.

```sh
test -f .env || cp -n .env.example .env  # preserve existing configuration
set -a
. ./.env
set +a
docker compose up -d --wait postgres
docker compose ps
docker compose exec -T postgres sh -c 'psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f /opt/anvaya/provision-local.sql'
```

If customizing the port or database name, update `ANVAYA_DB_URL` accordingly. Existing volumes retain the bootstrap credentials/database chosen at first initialization. For an IMP-001 volume, keep its original `ANVAYA_DB_USER` and `ANVAYA_DB_PASSWORD` as bootstrap settings. The provisioning command creates separate migration and runtime logins and transfers ownership of the public schema and existing Liquibase metadata to the migration role. It can be rerun safely. Existing login passwords are retained, so use matching configuration or rotate them explicitly through an administrator. Stop the backend before provisioning or upgrading an existing database. Source `.env` in each backend terminal if changing defaults. The four new settings have fictional local defaults, so an existing IMP-001 `.env` can continue to work. Never reuse these local values in production.

### Payment link key provisioning (required from IMP-008)

The backend requires a protected external keyring for every application startup. Create a local key once, outside the repository, using a restricted directory and a no-clobber write:

```sh
umask 077
mkdir -p "$HOME/.config/anvaya"
chmod 700 "$HOME/.config/anvaya"
(
  set -C
  { printf 'local-1='; openssl rand -base64 32; } > "$HOME/.config/anvaya/link-keys"
)
```

If the file already exists, retain it. Each line contains a unique stable nonsecret key ID, an equals sign, and the standard Base64 encoding of an independently generated 32-byte key. Keep the file mode 0600 (or a protected read-only secret mount) and never print or commit its contents. Set the following external environment variables in each backend terminal, or add them to your existing ignored `.env` without replacing its database settings.

```sh
export ANVAYA_LINK_KEY_FILE="$HOME/.config/anvaya/link-keys"
export ANVAYA_LINK_ACTIVE_KEY_ID=local-1
export ANVAYA_LINK_ENCRYPTION_BUDGET=10000
```

The `local` profile defaults the trusted share origin to `http://127.0.0.1:5173`. For the combined artifact set `ANVAYA_PUBLIC_ORIGIN=http://127.0.0.1:8080` (or the actual loopback UI port). Production requires a configured HTTPS origin. Startup rejects missing or invalid keyring configuration. Tests generate isolated temporary keyrings, and the CI smoke step generates and removes its own ephemeral key file.

Start the backend in one terminal from the repository root (source `.env` and export the link key settings again as needed).

```sh
cd backend
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

In another terminal:

```sh
cd frontend
npm ci
npm run dev
```

Open [http://127.0.0.1:5173](http://127.0.0.1:5173). The Vite server proxies `/api` to the loopback backend at port 8080 with the browser Host preserved for origin validation. The exact `/actuator/health` development probe proxies to the private management listener at port 8081. Check `curl --fail http://127.0.0.1:8081/actuator/health` for minimal `UP` status. The entry page provides registration and sign-in. The collector workspace requires a valid session.

## Build and verification

```sh
# Backend (from backend/)
./mvnw -B -ntp compile
./mvnw -B -ntp test
./mvnw -B -ntp verify   # requires Docker; includes PostgreSQL/Liquibase integration

# Frontend (from frontend/)
npm ci
npm run validate:api
npm run lint
npm run typecheck
npm run build
npx playwright install chromium
npm run test:e2e
ANVAYA_LIVE_TEST=1 npm run test:e2e -- --workers=1  # with PostgreSQL and backend running
```

The unit/smoke suite starts a database-independent Spring context, checks fail-closed HTTP security and runs ArchUnit dependency rules. The integration suite requires Docker and starts real PostgreSQL 17.12. It verifies fresh and metadata-only baseline migration, repeat execution, catalog shape, constraints, transactional rollback, restricted runtime access and management health. It fails if Docker is unavailable. The Playwright smoke suite exercises Chromium desktop/mobile and keyboard navigation; the live test additionally checks the development proxy against the running backend.

To verify eventual same-origin delivery, build the frontend first, then package and run the combined artifact with the database running:

```sh
npm --prefix frontend run build
cd backend
./mvnw -B -ntp -Pwith-frontend clean package
java -jar target/anvaya-0.1.0-SNAPSHOT.jar --spring.profiles.active=local --anvaya.security.register-ip-limit=20 --anvaya.security.auth-ip-limit=240
```

Open [http://127.0.0.1:8080](http://127.0.0.1:8080). With the packaged server running, `ANVAYA_LIVE_TEST=1 ANVAYA_PACKAGED_TEST=1 npm --prefix frontend run test:e2e -- --workers=1` (from root) also verifies assets load under CSP. `-Pwith-frontend` includes `frontend/dist` in the jar's static resources. Run `./mvnw -B -ntp -Pwith-frontend clean verify` for the CI-equivalent backend gate. Hosted CI runs only after GitHub receives changes; this task does not push or deploy.

If an existing local application occupies the default ports, run the packaged server with `--server.port=18080 --management.server.port=18081`. The browser suite can use a separate Vite port with `ANVAYA_LOCAL_API_PORT=18080 ANVAYA_LOCAL_MANAGEMENT_PORT=18081 ANVAYA_LOCAL_UI_PORT=15173 ANVAYA_LIVE_TEST=1 ANVAYA_PACKAGED_TEST=1 npm --prefix frontend run test:e2e -- --workers=1`. All listeners remain loopback-only. For cumulative live browser tests, use the temporary authentication and registration budgets shown in the packaged command (also usable as Spring Boot run arguments) and one Playwright worker. The suites create multiple fictional accounts on one IP and share the bounded password-hashing admission pool. Application defaults remain in effect for normal use.

### HTTP and UI conventions

Run `npm run validate:api` from `frontend/` to lint the approved OpenAPI 3.1 contract, resolve references, validate schema examples using JSON Schema 2020-12, and compare all operation IDs and routes to [the operation manifest](frontend/scripts/api-operations.json). Mark an operation implemented when its production MVC mapping exists. The backend context test compares actual mappings to the manifest. All 38 approved operations are implemented.

Use explicit string DTO fields for IDs, versions, paise and unbounded counts. Convert with `ApiValues` at the boundary and map invalid parsed values to `ApiInputException.invalidField`; use `malformed` for rejected query/path syntax. The strict JSON configuration rejects incompatible types before DTO validation. API responses use the configurable `anvaya.http.problem-type-base` URI prefix, server-generated correlation IDs and no-store caching. Keep entity mappings internal. The frontend `precision.ts` uses BigInt and exact decimal strings; use `collectorClient` with a response decoder, an in-memory CSRF provider and an optional expiry callback. UI primitives are in `ui.tsx`. Guest reads use the separate stateless PaymentLink boundary and a dedicated memory-only frontend request client.

### Collector identity and session configuration

- Registration creates the account and requires a separate sign-in. Email identity uses ASCII dot-atom syntax and DNS labels, Unicode White_Space trimming and locale-independent lowercasing. Plus tags and dots are preserved.
- Spring Security uses versioned `{argon2id-v1}` Argon2id with Bouncy Castle 1.87, 16-byte random salt, 32-byte hash, 64 MiB memory, three iterations and parallelism one. Verification uses the entire NFC-normalized password, preserving whitespace. Upgrades use conditional replacement after successful verification. Unknown identities perform dummy adaptive verification. Default concurrent hashing is two operations (`anvaya.security.hash-concurrency`). Benchmark and tune on the deployment host during IMP-018.
- The bundled [local seed blocklist](backend/src/main/resources/identity/common-passwords.txt) covers selected common and application-specific passwords. It has limited coverage of breached passwords. Replace it with an operator-maintained UTF-8 newline-delimited local list using `anvaya.security.password-blocklist=file:/path/to/list`; entries are NFC-normalized and lowercased for exact blocklist matching. Maintain the list offline and restart to reload. Password verification itself is case-sensitive. Passwords and derived values stay local.
- Sessions use `ANVAYA_SESSION` on the loopback `local` profile and `__Host-ANVAYA_SESSION` with Secure on the production profile. Both are host-only, HttpOnly, SameSite=Lax session cookies with path `/` and cookie-only tracking. Idle expiry is 30 minutes and absolute authenticated expiry is 12 hours (`anvaya.security.absolute-session-lifetime`). Sign-in rotates the ID and discards the old CSRF token. Sign-out invalidates the session and expires the cookie. A restart requires sign-in again.
- Configure `ANVAYA_PUBLIC_ORIGIN` as the canonical HTTPS origin in the `prod` profile. The application rejects foreign/null mutation origins, accepts established same-origin Fetch Metadata or Referer when Origin is absent, and ignores arbitrary forwarded headers. Proxy TLS, trusted forwarding and proxy-side admission enforcement are assigned to IMP-018.
- In-process fixed-window budgets default to 60 auth/bootstrap requests per IP/minute, 30 sign-in attempts per IP/15 minutes, five failed sign-ins per canonical email/15 minutes and five registrations per IP/hour. The corresponding `anvaya.security.{auth-ip,sign-in-ip,failed-sign-in,register-ip}-{limit,window}` properties configure thresholds and durations. `anvaya.security.rate-key-capacity` defaults to 10,000, with expired entries removed on access and admission rejected when full. Counters and session state reset on restart. Rejections return 429 with Retry-After. No automatic retry is issued by the React forms.

Guest retrieval defaults to 60 requests per valid link/minute and 180 per client IP/minute. Replacement defaults to five regeneration requests per obligation/minute. Configure the corresponding `anvaya.security.{guest-link,guest-ip,link-regeneration}-{limit,window}` properties. These are local fixed-window budgets pending deployment tuning.

### Operator-controlled payment link key rotation

Rotation is internal to Payment Links and preserves the token, SHA-256 digest, owner, obligation and history of every valid link, including those for paid or cancelled obligations. Revoked links contain no recoverable envelope. The operator must control the application process and secret file.

1. Stop all instances using the old active key before switching issuance. Protect the existing file and backup copies. Create a fresh independently generated key with a distinct nonsecret ID in a replacement protected keyring containing the existing keys as well. Install it through the external secret configuration, point `ANVAYA_LINK_KEY_FILE` at it and select the new ID with `ANVAYA_LINK_ACTIVE_KEY_ID`. Keep previous keys available.
2. Reserve an encryption budget for the new process. Use at most 2^20 total AES-GCM encryptions per key across all processes, startups, failed transactions and rotation attempts. `ANVAYA_LINK_ENCRYPTION_BUDGET` is the maximum per-process allocation (default 10,000; bounded to 1–1,048,576). The process fails safely when exhausted. Record allocated budgets externally by key ID, conservatively treating each allocation as consumed, including on interruption. Allocate another process budget only within the per-key total. Schedule rotation before the total is reached. For uncertain restoration, provision a fresh active key.
3. Use the normal packaged startup command with the explicit operator arguments `--anvaya.links.rotate-on-startup=true --anvaya.links.rotation-batch-size=100`. Each invocation checks that all referenced active-envelope keys are available and rotates up to 100 candidates in separate READ COMMITTED transactions. Each transaction locks the owned obligation and exact link, rechecks revocation and key ID, verifies recovered digest, encrypts using a fresh nonce, verifies the new envelope and updates only the ciphertext and key ID. An error fails startup safely. Committed rows are retained.
4. Check the safe completion counts (rotated, remaining and active envelope counts by nonsecret key ID). Stop the maintenance process and repeat with the same new active key until remaining is zero. A restarted batch skips already migrated and revoked links. Verify recovery under the new configuration using authorized internal testing. Never print share URLs or credential material. Start normal service without the rotation switch.
5. Retire previous keys only after verifying no active envelopes reference them and addressing protected historical copies, WAL and backup retention. Restrict historical secret and backup access separately. A missing historical key prevents recovery of affected valid links. Digest lookup does not require decryption. An authorized collector can revoke or replace an eligible link using its exact latest link identity. Backup recovery remains deferred to P1.

## Configuration and limitations

Default configuration requires external `ANVAYA_DB_URL`, `ANVAYA_RUNTIME_USER`, `ANVAYA_RUNTIME_PASSWORD`, `ANVAYA_MIGRATION_USER` and `ANVAYA_MIGRATION_PASSWORD`. `ANVAYA_DB_USER` and `ANVAYA_DB_PASSWORD` are local Compose bootstrap settings. The `local` profile supplies loopback development defaults. The application uses the runtime login and Liquibase uses the migration login. Hibernate DDL remains disabled.

IMP-002 creates all twelve domain tables. The migration login owns the schema, Liquibase metadata and domain objects. A provisioned NOLOGIN role, `anvaya_application`, grants the runtime login domain SELECT, INSERT, approved column updates and membership/selection deletion. Runtime cannot alter schema or Liquibase metadata, delete financial history, or update original payment facts and result deliveries. Eligibility, exact-set issuance, irreversible transitions and scoped access still require the approved application transactions.

For production provisioning, an operator must provision a private UTF-8 PostgreSQL database, a non-superuser migration login owning the application schema, the `anvaya_application` NOLOGIN role, and a separate non-superuser runtime login inheriting that role. Restrict PUBLIC schema creation and database access, supply credentials through the deployment secret configuration, and verify grants and backup/restore before release. The release Compose initialization invokes the same provisioning SQL on its own empty dedicated volume; existing developer volumes continue to use the unchanged developer procedure. For release provisioning and HTTPS configuration, see [release operations](release/README.md). Backup recovery remains P1 and production deployment validation requires an authorized host.

Migrations are forward-only. Preserve applied changesets and review every new additive changeset against a disposable PostgreSQL copy before applying to an existing database. PostgreSQL transactional DDL rolls back a failing changeset, while earlier independently committed changesets remain applied. The initial schema has no automatic destructive rollback. Recover using an approved forward fix or a separately validated backup/restore procedure. Keep the named volume intact. See [IMP-002 evidence](evidence/implement/IMP-002.md) for verification and remaining service-level work.

Stop frontend/backend with Ctrl+C, then stop the database from the repository root:

```sh
docker compose down
```

This preserves the named data volume. Avoid `docker compose down -v` unless intentionally deleting all local database data.

### Durable simulated payments (IMP-015)

The guest page starts the full issued amount, displays the original attempt deadline, and retrieves authoritative pending and terminal status. After a recorded failure, choose **Retry simulated payment** to start a distinct attempt. The collector can refresh financial details, review attempt and result delivery history, and see simulated receipts in normal reconciliation. No real money is transferred.

Each initiation commits an attempt and its stable result UUID and planned outcome together. The worker claims one eligible instruction using `FOR UPDATE SKIP LOCKED`, commits the claim, then delivers the persisted result under the obligation and attempt locks. It records the disposition and any accepted payment in one business transaction. Conditional acknowledgment requires the current claim token and unexpired lease. If the process stops after financial commit, redelivery preserves the terminal attempt and adds an independent audit occurrence. An interrupted financial transaction rolls back in full.

Server-side configuration (Spring property names, configurable via the corresponding environment variables):

| Property | Default / policy |
|---|---|
| `anvaya.simulation.delay` | `5s` (0–10 minutes), independent of the fixed five-minute business deadline |
| `anvaya.simulation.planned-outcome` | `SUCCESS` (use `FAILURE` only in isolated tests) |
| `anvaya.simulation.poll-delay` | `1s`, one claim per poll |
| `anvaya.simulation.lease` | `30s` (positive, at most 10 minutes) |
| `anvaya.simulation.maximum-claims` | 5 (1–20); technical backoff 2, 4, 8, 16 seconds capped at 16 with up to 250 ms jitter |
| `anvaya.simulation.recovery-delay` / `recovery-batch` | `5s` / 100 (1–500) |
| `anvaya.simulation.timeout-sweep-delay` / `timeout-batch` | `5s` / 100 (1–500) |
| `anvaya.simulation.worker-enabled` | `true`; isolated tests can disable the scheduled worker for controlled transaction barriers |

New-attempt admission remains five per obligation per minute by default. Pending replays consume the ordinary guest request budget. The timeout sweep and authorized status reads use post-lock PostgreSQL wall-clock time. Recovery reschedules expired claims or retains an EXHAUSTED record with a safe diagnostic code, without revising the business deadline. Exhausted work requires operator investigation; do not alter accepted financial facts or reset deadlines. The worker uses bounded event/disposition counters, queue depth and oldest-ready age gauges, and delay/processing timers in Micrometer and structured lifecycle logs. Development management exposure remains restricted to health. The production release overlay exposes metrics only on the container loopback management listener; consult [release operations](release/README.md).

#### Isolated deterministic demo

Use a fresh, separately provisioned fictional PostgreSQL database and external keyring, following the Compose/provisioning instructions above with a unique Compose project and database port. Enable the `demo` profile only in this isolated environment. To seed a collector with two issued obligations on the first startup, set a strong fictional password in the environment and run:

```sh
# Set ANVAYA_DB_URL, runtime/migration credentials, link keyring and public origin for the isolated database.
# Set ANVAYA_DEMO_PASSWORD from a private local environment before the following command.
cd backend
./mvnw spring-boot:run -Dspring-boot.run.profiles=local,demo \
  -Dspring-boot.run.arguments=--anvaya.demo.seed=true
```

Run `npm run dev` in `frontend/`. Sign in as `simulation-demo@example.test` with the chosen demo password. Open **Simulation demonstration** and use the normal collector copy-link action for **Successful Payment** and **Failure Retry**. Start each simulated payment through its private guest link. The first succeeds on attempt 1 and the second fails on attempt 1, then succeeds on deliberate attempt 2. This server-only demo policy uses the immutable issued collection title and participant name, with the allocated attempt number. No scenario selection is available to the guest. The planned outcome is persisted at initiation and stays stable on technical retries. The demo policy is disabled when the `prod` profile is active.

On subsequent starts with the same database use `local,demo` without `--anvaya.demo.seed=true` to retain existing demo obligations and work. The seed is a one-time setup on a fresh database. To repeat a completed demonstration, issue a fresh collection titled `Simulation demonstration` from the same fictional roster through normal collector actions. For the packaged artifact use `--spring.profiles.active=local,demo` and the same isolated configuration. To run the real browser demo checks, use `ANVAYA_LIVE_TEST=1 ANVAYA_DEMO_TEST=1 npm --prefix frontend run test:e2e -- --workers=1` (plus `ANVAYA_PACKAGED_TEST=1` against the combined artifact).

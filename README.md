# Anvaya

Anvaya is a collection-management application for reusable participant rosters, individual full-payment obligations, private guest links, simulated payments, external payment recording, reconciliation and reminder preparation.

IMP-001 establishes the engineering foundation. The browser shell is available; domain features and APIs begin in subsequent approved tasks. See [PLAN-001](docs/planning/implementation-plan.md) and [IMP-001 verification evidence](evidence/implement/IMP-001.md).

## Technology and prerequisites

- Java 21 LTS (CI uses Temurin 21.0.13.1+2; local inspection found OpenJDK 21.0.1, which should be upgraded to a patched distribution). Maven 3.9.11 via Maven Wrapper 3.3.4, with a distribution checksum.
- Spring Boot 3.5.16 manages Spring Framework/MVC 6.2.19, Spring Security 6.5.11, Spring Data JPA 3.5.13, Liquibase 4.31.1, JDBC 42.7.11, Micrometer 1.15.12, JUnit 5.12.2 and Testcontainers 1.21.4. ArchUnit 1.4.1 checks package boundaries.
- PostgreSQL 17.12 (official `postgres:17.12-bookworm` image, Linux amd64 and arm64). Install and start a Docker Engine/Desktop with Compose v2 supporting `up --wait` (CI pins 2.40.3). Local verification completed with Docker Desktop 4.103.0, Engine 29.10.2 and Compose v5.8.1.
- Node.js 24.21.0 and npm 11.19.0; React 19.3.1, TypeScript 6.0.3, Vite 8.4.5, ESLint 10.17.0, typescript-eslint 8.77.0, Playwright 1.66.1. Install these via your preferred Node version manager and npm. Frontend dependencies are exact and resolved by `package-lock.json`.
- Git, a terminal and Playwright-managed Chromium. On Linux CI, install Chromium with its system dependencies using `npx playwright install --with-deps chromium`.

Spring Boot's managed dependency set and the Node 24 LTS line minimize independent compatibility decisions. PostgreSQL 17 is supported through November 2029. Vite 8 supports Node 24. CI actions are pinned to commit SHAs on Ubuntu 24.04. The local Docker host version depends on the installed supported runtime.

## Repository structure

- `backend/` — Java application, Maven wrappers, configuration, changelog and backend tests.
- `backend/src/main/java/com/anvaya/` — eight capability packages (`identity`, `participants`, `collections`, `obligations`, `links`, `simulation`, `reconciliation`, `reminders`) plus `config`. Future public module interfaces belong in `api` subpackages and private implementation in `internal`; application orchestration will have its own package.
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
```

If customizing the port or database name, update `ANVAYA_DB_URL` accordingly. Existing volumes retain the credentials/database chosen at first initialization. Source `.env` in each backend terminal if changing defaults. Do not reuse these local values in production.

Start the backend in one terminal from the repository root (source `.env` again if using overrides).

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

Open [http://127.0.0.1:5173](http://127.0.0.1:5173). The Vite server proxies `/api` to the loopback backend at port 8080. The exact `/actuator/health` development probe proxies to the private management listener at port 8081. Check `curl --fail http://127.0.0.1:8081/actuator/health` for minimal `UP` status. The browser shell requires no account and implements no payment functionality.

## Build and verification

```sh
# Backend (from backend/)
./mvnw -B -ntp compile
./mvnw -B -ntp test
./mvnw -B -ntp verify   # requires Docker; includes PostgreSQL/Liquibase integration

# Frontend (from frontend/)
npm ci
npm run lint
npm run typecheck
npm run build
npx playwright install chromium
npm run test:e2e
ANVAYA_LIVE_TEST=1 npm run test:e2e  # with PostgreSQL and backend running
```

The unit/smoke suite starts a database-independent Spring context, checks fail-closed HTTP security and runs ArchUnit dependency rules. The separate integration test requires Docker and starts real PostgreSQL 17.12, checks connectivity, Liquibase metadata and management health. It fails if Docker is unavailable. The Playwright smoke suite exercises Chromium desktop/mobile and keyboard navigation; the live test additionally checks the development proxy against the running backend.

To verify eventual same-origin delivery, build the frontend first, then package and run the combined artifact with the database running:

```sh
npm --prefix frontend run build
cd backend
./mvnw -B -ntp -Pwith-frontend clean package
java -jar target/anvaya-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
```

Open [http://127.0.0.1:8080](http://127.0.0.1:8080). With the packaged server running, `ANVAYA_LIVE_TEST=1 ANVAYA_PACKAGED_TEST=1 npm --prefix frontend run test:e2e` (from root) also verifies assets load under CSP. `-Pwith-frontend` includes `frontend/dist` in the jar's static resources. Run `./mvnw -B -ntp -Pwith-frontend clean verify` for the CI-equivalent backend gate. Hosted CI runs only after GitHub receives changes; this task does not push or deploy.

## Configuration and limitations

Default configuration requires external database settings. The `local` profile supplies only loopback development defaults; `prod` requires separate external migration credentials and secure cookies. No domain schema, authentication, domain API, contract semantic check or financial concurrency tests exist yet. Liquibase starts with an empty master changelog and Hibernate schema generation is disabled. Production HTTPS/proxy, privileges, image release and deployment validation remain for the approved later tasks.

Stop frontend/backend with Ctrl+C, then stop the database from the repository root:

```sh
docker compose down
```

This preserves the named data volume. Avoid `docker compose down -v` unless intentionally deleting all local database data.

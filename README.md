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
docker compose exec -T postgres sh -c 'psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f /opt/anvaya/provision-local.sql'
```

If customizing the port or database name, update `ANVAYA_DB_URL` accordingly. Existing volumes retain the bootstrap credentials/database chosen at first initialization. For an IMP-001 volume, keep its original `ANVAYA_DB_USER` and `ANVAYA_DB_PASSWORD` as bootstrap settings. The provisioning command creates separate migration and runtime logins and transfers ownership of the public schema and existing Liquibase metadata to the migration role. It can be rerun safely. Existing login passwords are retained, so use matching configuration or rotate them explicitly through an administrator. Stop the backend before provisioning or upgrading an existing database. Source `.env` in each backend terminal if changing defaults. The four new settings have fictional local defaults, so an existing IMP-001 `.env` can continue to work. Never reuse these local values in production.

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
npm run validate:api
npm run lint
npm run typecheck
npm run build
npx playwright install chromium
npm run test:e2e
ANVAYA_LIVE_TEST=1 npm run test:e2e  # with PostgreSQL and backend running
```

The unit/smoke suite starts a database-independent Spring context, checks fail-closed HTTP security and runs ArchUnit dependency rules. The integration suite requires Docker and starts real PostgreSQL 17.12. It verifies fresh and metadata-only baseline migration, repeat execution, catalog shape, constraints, transactional rollback, restricted runtime access and management health. It fails if Docker is unavailable. The Playwright smoke suite exercises Chromium desktop/mobile and keyboard navigation; the live test additionally checks the development proxy against the running backend.

To verify eventual same-origin delivery, build the frontend first, then package and run the combined artifact with the database running:

```sh
npm --prefix frontend run build
cd backend
./mvnw -B -ntp -Pwith-frontend clean package
java -jar target/anvaya-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
```

Open [http://127.0.0.1:8080](http://127.0.0.1:8080). With the packaged server running, `ANVAYA_LIVE_TEST=1 ANVAYA_PACKAGED_TEST=1 npm --prefix frontend run test:e2e` (from root) also verifies assets load under CSP. `-Pwith-frontend` includes `frontend/dist` in the jar's static resources. Run `./mvnw -B -ntp -Pwith-frontend clean verify` for the CI-equivalent backend gate. Hosted CI runs only after GitHub receives changes; this task does not push or deploy.

If an existing local application occupies the default ports, run the packaged server with `--server.port=18080 --management.server.port=18081`. The browser suite can use a separate Vite port with `ANVAYA_LOCAL_API_PORT=18080 ANVAYA_LOCAL_MANAGEMENT_PORT=18081 ANVAYA_LOCAL_UI_PORT=15173 ANVAYA_LIVE_TEST=1 ANVAYA_PACKAGED_TEST=1 npm --prefix frontend run test:e2e`. All listeners remain loopback-only.

### HTTP and UI conventions

Run `npm run validate:api` from `frontend/` to lint the approved OpenAPI 3.1 contract, resolve references, validate schema examples using JSON Schema 2020-12, and compare all operation IDs and routes to [the operation manifest](frontend/scripts/api-operations.json). Mark an operation implemented when its production MVC mapping exists. The backend context test compares actual mappings to the manifest. IMP-003 has zero product operations.

Use explicit string DTO fields for IDs, versions, paise and unbounded counts. Convert with `ApiValues` at the boundary and map invalid parsed values to `ApiInputException.invalidField`; use `malformed` for rejected query/path syntax. The strict JSON configuration rejects incompatible types before DTO validation. API responses use the configurable `anvaya.http.problem-type-base` URI prefix, server-generated correlation IDs and no-store caching. Keep entity mappings internal. The frontend `precision.ts` uses BigInt and exact decimal strings; use `collectorClient` with a response decoder, an in-memory CSRF provider and an optional expiry callback. UI primitives are in `ui.tsx`. Guest authorization remains a separate later slice.

## Configuration and limitations

Default configuration requires external `ANVAYA_DB_URL`, `ANVAYA_RUNTIME_USER`, `ANVAYA_RUNTIME_PASSWORD`, `ANVAYA_MIGRATION_USER` and `ANVAYA_MIGRATION_PASSWORD`. `ANVAYA_DB_USER` and `ANVAYA_DB_PASSWORD` are local Compose bootstrap settings. The `local` profile supplies loopback development defaults. The application uses the runtime login and Liquibase uses the migration login. Hibernate DDL remains disabled.

IMP-002 creates all twelve domain tables. The migration login owns the schema, Liquibase metadata and domain objects. A provisioned NOLOGIN role, `anvaya_application`, grants the runtime login domain SELECT, INSERT, approved column updates and membership/selection deletion. Runtime cannot alter schema or Liquibase metadata, delete financial history, or update original payment facts and result deliveries. Eligibility, exact-set issuance, irreversible transitions and scoped access still require the approved application transactions.

For production provisioning in IMP-018, an operator must provision a private UTF-8 PostgreSQL database, a non-superuser migration login owning the application schema, the `anvaya_application` NOLOGIN role, and a separate non-superuser runtime login inheriting that role. Restrict PUBLIC schema creation and database access, supply credentials through the deployment secret configuration, and verify grants and backup/restore before release. The local bootstrap script is for local development volumes. Production HTTPS/proxy, backup recovery, versioned images and deployment validation remain deferred.

Migrations are forward-only. Preserve applied changesets and review every new additive changeset against a disposable PostgreSQL copy before applying to an existing database. PostgreSQL transactional DDL rolls back a failing changeset, while earlier independently committed changesets remain applied. The initial schema has no automatic destructive rollback. Recover using an approved forward fix or a separately validated backup/restore procedure. Keep the named volume intact. See [IMP-002 evidence](evidence/implement/IMP-002.md) for verification and remaining service-level work.

Stop frontend/backend with Ctrl+C, then stop the database from the repository root:

```sh
docker compose down
```

This preserves the named data volume. Avoid `docker compose down -v` unless intentionally deleting all local database data.

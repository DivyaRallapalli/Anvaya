# ARCH-003 — API contracts and security design evidence

**Lifecycle stage** — Design (API and application security).  
**Deliverable** — Version 1.0, Approved.  
**Inputs** — [DISC-001](../../docs/discovery/problem-understanding.md), [REQ-001](../../docs/requirements/product-requirements.md), [ARCH-001](../../docs/architecture/high-level-architecture.md), [ARCH-002](../../docs/architecture/domain-model-and-database-design.md).

## Objective

Translate approved P0 product behavior and the modular monolith's domain, database and transaction design into practical collector and guest REST contracts, separate authorization boundaries, precise idempotency/recovery behavior, proportional security controls and a traceable implementation validation plan. Deliver repository-local Markdown and an OpenAPI 3.1 contract after human review.

## Codex contributions

During the proposal, Codex inspected the Anvaya repository and read all four approved documents. It proposed a versioned REST interface, explicit DTOs with exact decimal-string serialization, a common error model, collector and guest workflows, request-identity contracts, session and payment-capability security, credential encryption and rotation, tenant ownership enforcement, six Mermaid sequence diagrams, a threat model and planned API/security checks. It reviewed primary sources for Spring Security session, password, CSRF and logout behavior, Spring Boot cookies and Actuator security, NIST password guidance, RFC 9457 and Java authenticated encryption. It presented the design and nine high-impact decisions in chat. No repository files were created during the proposal.

During finalization, Codex incorporated the product owner's explicit approval and seven groups of refinements. It created the three requested local files and checked the OpenAPI 3.1 YAML against the architecture catalog, baseline PRD requirement IDs, status codes, security schemes and example schema shapes. The six sequence diagrams reuse the existing obligation-first and activation locking protocols. The design retains the twelve-table schema and eight approved modules.

## Alternatives evaluated and human-approved decisions

The product owner approved ASD-001 through ASD-009, including the alternatives, recommendations and trade-offs as refined. The [approved decision record](../../docs/architecture/api-contracts-and-security-design.md#11-approved-api-and-security-decisions) records the rationale.

| Decision | Alternatives evaluated | Human-approved outcome |
|---|---|---|
| ASD-001 | JSON numeric values or exact decimal strings | Decimal strings for BIGINT identities, versions and integer-paise values, exact aggregation |
| ASD-002 | URL fragment/header, protected URL path or header alone | Fragment delivery with immediate removal and explicit PaymentLink header, memory-only credential |
| ASD-003 | Blind/generic retry versus domain-specific transaction semantics | Reviewed draft version, durable manual UUID, replay even after reversal, exact stale-link conflict |
| ASD-004 | Automatic retry versus reviewed latest attempt | Expected latest attempt number and original pending attempt reuse, explicit eligible retry |
| ASD-005 | Email syntax/canonicalization choices, bcrypt or Argon2id | Canonical ASCII email identity, Argon2id, 15–128 code point policy and local blocklist |
| ASD-006 | Long-lived authentication, token authentication or server sessions | Approved secure host-only server session with fixed idle/absolute expiry, session CSRF and isolated guest authorization |
| ASD-007 | Hash-only, signed link or recoverable opaque credential | 256-bit opaque token, SHA-256 digest, AES-256-GCM envelope and separate active/previous keys |
| ASD-008 | Unbounded or bounded input | Validation limits, exact field/date validation, bounded pagination and selection |
| ASD-009 | Unbounded traffic, separate infrastructure or bounded local controls | Configurable in-process and proxy limits for the single deployment |

## Product owner refinements

- **Guest authorization** — Explicit PaymentLink header isolated from collector sessions and cookies, stateless exact guest endpoints, narrowly scoped CSRF exemption, same-origin/no permissive CORS. Include the authenticated collector opening a guest link in the same browser as a security test.
- **Private link handling** — Extract and immediately remove the URL fragment, keep token in memory only, exclude it from persistent storage, cookies and logs, explain reopening the original link after reload. Redact credentials and authorization headers in application and proxy telemetry.
- **Idempotent manual confirmation** — Retain request UUID for technical retries, return original payment and current reversal state on a matching replay, return deterministic conflict for changed details. If UUID is lost after uncertain completion, reconcile payment history and require explicit collector action before another command. No automatic fresh submission after reload/ambiguity.
- **Simulation demonstration** — Persist the trusted deterministic result identity and outcome. Use isolated server-configured demo fixtures that give success and first-attempt failure followed by success on retry through normal user workflows, without manual database edits or restarts between scenarios. No public result or scenario-control endpoint, and no real money movement.
- **Operational simplicity** — Local password blocklist without external password transmission, active and previous encryption keys with a safe operator rotation procedure, no key-management HTTP interface or automated platform, bounded configurable local rate limits with no extra infrastructure, explicit production/development cookie profiles.
- **Reminder copying** — Recheck exact reviewed link and obligation eligibility at the server, handle clipboard failure with selectable text/user-initiated copy fallback and avoid claiming success or delivery without confirmation. Authorization represents state at server check time.
- **Contract consistency** — Use precision-safe identifiers and monetary values, internally coherent illustrative examples, structured error categories and status-specific error codes, defined public routes with matching security requirements. Internal result processing remains in-process.

## Model and reasoning effort

| Interaction | Model | Reasoning effort |
|---|---|---|
| Initial API contracts and security design proposal | GPT-6.2 Sol | High |
| Architecture finalization, OpenAPI specification and evidence | GPT-6.2 Sol | High |

### Selection rationale

High reasoning effort was selected for the initial design because
authorization, link revocation, payment deadline races, transactional
consistency, financial idempotency and database constraints require
multi-step reasoning and evaluation of competing approaches.

High reasoning effort was retained during finalization because
generating the OpenAPI specification and verifying consistency across
38 API operations, security contracts, schemas and previously approved
architecture decisions required careful cross-document reasoning.

The model and reasoning-effort settings were manually verified
by the product owner through the Codex desktop application.

OpenAI Codex performed the work. No third-party AI coding agents,
extra editor artifacts or external canvases were used.

## Deliverables

- [Approved API contracts and security design](../../docs/architecture/api-contracts-and-security-design.md)
- [OpenAPI 3.1 contract](../../docs/architecture/openapi.yaml)
- [Design evidence (this file)](ARCH-003.md)

## Planned validation and actual document checks

The approved design specifies [38 planned API and security scenarios](../../docs/architecture/api-contracts-and-security-design.md#10-planned-api-and-security-validation), mapped to PRD and ARCH-002 DB scenarios where applicable. Coverage includes session fixation and invalidation, CSRF and isolated guest authorization, cross-collector/nested-resource checks, invalid and revoked capabilities, precise money/IDs, manual replay after reversal, duplicate references, timeout and link races, trusted simulation, secure credential rotation, redaction, rate limiting, clipboard behavior and recovery after uncertain requests. The broader approved acceptance suite contains all 47 P0 functional requirements, 12 P0 non-functional requirements and 46 ARCH-002 database scenarios.

Document-level verification performed during finalization:

- Parsed OpenAPI YAML locally using Ruby Psych `YAML.safe_load`; checked YAML mapping keys for duplicates and verified a lossless YAML-to-JSON round trip.
- Targeted local contract checks resolved all 759 internal references and validated 120 request/response/schema examples against the JSON Schema keywords used by the contract. Independently checked the manual reversal replay, reconciliation arithmetic and five-minute guest initiation example deadlines.
- Compared the Markdown endpoint catalog and OpenAPI for all 33 paths and 38 operations, including HTTP methods, access requirements, request schema names, pagination/filter parameters, successful statuses and schemas, operation-specific error codes and PRD mappings. All 47 P0 functional requirement identifiers have direct OpenAPI mappings.
- Checked prior approved document consistency, all nine approved decisions, all finalization refinements, repository-relative links and final Git status.

These are static document checks. A dedicated full OpenAPI 3.1 semantic validator was not locally available and was not executed. The targeted schema/example checker is limited to the keywords used by this document. Schema constraints that require current business state, server normalization or database time remain implementation/test responsibilities. No application code, migrations, infrastructure configuration, database tests, application/security tests, performance measurements or executable demo results have been produced. No screenshots, usage metrics or session links are claimed.

## Remaining dependencies and limitations

Pin compatible Spring Boot, Spring Security, PostgreSQL and other engineering foundation versions and configure build/deployment tooling. Implement application DTOs, authentication and exact security chain behavior, owner-scoped database access, validated commands, durable simulation and demo fixtures, key provisioning/rotation, password blocklist, proxy redaction and browser workflows. Validate the specification with a dedicated OpenAPI 3.1 validator in engineering foundation/CI as available and run the approved contract, database, browser, security, concurrency and measured workload tests. Future P1 backup recovery and link validity after restore require verification. Forwarded valid links carry their capability, and manual external receipt accuracy continues to depend on the collector's independent verification.

The milestone ends with the three design/evidence files. Earlier approved documents remain intact. No staging, commit or push is part of ARCH-003.

## Visual evidence

- [Codex API and security design proposal](screenshots/ARCH-003-01-design-proposal.png)
- [Human review, approval and refinements](screenshots/ARCH-003-02-human-approval.png)
- [Final deliverables and verification](screenshots/ARCH-003-03-final-deliverables.png)
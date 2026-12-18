# ARCH-001 — Architecture design evidence

**Lifecycle stage** — Design (high-level system architecture).  
**Deliverable** — Version 1.0, Approved.  
**Inputs** — [DISC-001](../../docs/discovery/problem-understanding.md) and [REQ-001 v1.0](../../docs/requirements/product-requirements.md).

## Objectives

Design a maintainable solo-developer MVP with reliable obligation and payment handling, collector-level isolation, private payer links, restart-safe asynchronous simulation and consistent reconciliation. Prioritize the approved P0 requirements and retain a clear future evolution path.

## Codex contributions

During the initial architecture interaction, Codex inspected the repository, read both approved documents and produced a structured proposal in chat. It evaluated architecture and asynchronous processing alternatives, proposed the preferred stack, established module boundaries and data ownership, described conceptual transactions, concurrency, timeout and recovery behavior, and proposed security, reporting, testing, observability and deployment strategies. It included Mermaid architecture, module dependency, deployment and sequence diagrams and nine architecture decisions for human review. It consulted primary PostgreSQL, Kafka and Spring Security documentation for relevant technical concepts.

During finalization, Codex incorporated the product owner's approval and clarifications into repository Markdown, retained the approved PRD as the source of truth, and checked document-level coverage. No application implementation, database migration or detailed API contract was produced.

## Alternatives and human approval

The product owner reviewed the initial proposal and explicitly approved ADR-001 through ADR-009. The underlying rationale, alternatives and trade-offs are documented in the [approved decision record](../../docs/architecture/high-level-architecture.md#16-approved-architecture-decision-record).

| Decision | Alternatives considered | Approved outcome |
|---|---|---|
| ADR-001 | Layered monolith, modular monolith, microservices | Modular monolith |
| ADR-002 | Separate ownership, unified fulfillment domain | Unified obligation and payment consistency boundary |
| ADR-003 | Optimistic concurrency, row locks, serializable transactions, distributed locking | PostgreSQL row-level locking and database-enforced integrity |
| ADR-004 | In-memory scheduling, PostgreSQL work, Kafka | Durable PostgreSQL-backed asynchronous processing |
| ADR-005 | Browser timing, scheduler-only expiry, persisted deadline | Authoritative persisted deadline |
| ADR-006 | Sessions, JWT, external identity provider | Server-side sessions and collector-level access isolation |
| ADR-007 | Signed links, hash-only credentials, recoverable opaque credentials | Revocable opaque payment links |
| ADR-008 | Stored counters, async projections, direct aggregation | Direct snapshot-consistent aggregation |
| ADR-009 | Separate frontend hosting, same-origin deployment, independent services | Same-origin frontend and backend deployment |

## Refinements after review

The product owner specified the following refinements, which Codex incorporated into the final architecture:

- Java 21 LTS, with compatible Spring Boot, PostgreSQL and dependency versions pinned during engineering foundation.
- Persist a deterministic simulation outcome and stable result identity across technical retries. Recover worker claims after process failure, committing claims before financial processing to avoid retaining queue-claim locks.
- At-least-once delivery with exactly-once business effect.
- Consistent business lock acquisition order across financial mutations and link revocation, with the detailed protocol deferred to database design.
- Evaluate authoritative PostgreSQL wall-clock time after relevant business locks are acquired and enforce the original five-minute deadline.
- Database constraints as final safeguards for active successful payment, unresolved pending attempt, collector-scoped active UPI reference and issued obligation uniqueness. Translate conflicts into appropriate domain rejections with atomic rollback.
- Established authenticated encryption for recoverable link credentials, separate key custody and redaction of sensitive information from application and operational logs.
- Explicit adoption criteria for deferred Kafka, Redis, gRPC and Kubernetes.
- Clear distinction between approved architecture, proposed validation targets and measured results.

## Deliberately deferred technologies

Kafka adds independent durable event consumers and replay but requires publication and consumer consistency design. PostgreSQL-backed processing is sufficient for the MVP. Redis requires a measured cache or shared-session need. gRPC requires a justified independently deployed service interface. Kubernetes requires operational and availability needs beyond the initial single-host deployment. Event sourcing is deferred because the required audit trail can be preserved through transactional business history.

## Model and reasoning effort

| Interaction | Model | Reasoning effort |
|---|---|---|
| Initial architecture analysis and proposal | GPT-6.3 Astra | High |
| Architecture approval, finalization and evidence | GPT-6.2 Sol | Medium |

Higher reasoning effort is appropriate for initial architecture analysis because it involves comparing architectures, evaluating competing consistency guarantees, modelling concurrency and timeout races, and mapping security and recovery decisions to interdependent product rules. Moderate reasoning effort is appropriate during finalization because the human owner has resolved the high-impact choices, and the remaining work involves precise incorporation of refinements, maintaining internal consistency and checking coverage against the approved PRD.

## Tool-history clarification

The initial interaction ran within Codex. The available tool history shows Codex read an available Canvas skill whose instructions directed it to produce a Canvas artifact in a Cursor-managed directory for architecture reviews. Codex generated that artifact using its file-editing tool. A later shell call used Node to syntax-check the artifact using the TypeScript library bundled with an installed Cursor application. The recorded calls contain no invocation of a Cursor or other third-party AI agent. The prior editor-specific artifact is excluded from contest evidence. Finalization follows the user's explicit Codex-only, repository-local Markdown and Mermaid requirements.

## Final deliverables

- [Approved high-level system architecture](../../docs/architecture/high-level-architecture.md)

## Remaining design dependencies and validation limitations

Domain modelling, detailed database structures and locking protocol, API contracts, security and encryption-key design, and engineering foundation version selection remain subsequent tasks. The architecture specifies an intended design. No application performance, concurrency, reliability, security or acceptance-test results have been measured. The performance thresholds and user validation targets in the PRD remain proposed targets. No execution metrics, screenshots, session links or test outcomes are claimed for ARCH-001.

## Visual evidence

- [Initial architecture proposal](screenshots/ARCH-001-01-architecture-proposal.png)
- [Architecture decisions and approval](screenshots/ARCH-001-02-architecture-decisions.png)
- [Final deliverables and verification](screenshots/ARCH-001-03-finalization.png)

# ARCH-001 — High-Level System Architecture

**Project** — Anvaya  
**Version** — 1.0  
**Status** — Approved  
**Date** — 19 December 2026  
**Sources** — [DISC-001](../discovery/problem-understanding.md), [REQ-001 v1.0](../requirements/product-requirements.md)

The product owner approved ADR-001 through ADR-009 and the refinements incorporated here. REQ-001, including its thirteen resolved product decisions, governs product behavior. Architecture decisions describe the intended implementation. All acceptance and performance targets remain unmeasured.

## 1. Overview and objectives

Anvaya helps collectors reuse participant rosters, issue individual full-payment obligations, collect via simulated online outcomes or record externally received cash and UPI, reconcile dues and prepare individual reminders. Guest payers access their own request through private links.

The approved architecture is a modular monolith with Java 21 LTS, Spring Boot, React, TypeScript and PostgreSQL. One transactional boundary governs obligations and payments. Durable database-backed asynchronous simulation supports restart recovery and repeat delivery. Same-origin delivery and one initial deployment keep operations manageable for a solo developer.

Objectives:

- Preserve payment integrity, auditability and collector-level isolation across retries, concurrency and failures.
- Provide accurate, current dues and historical records.
- Deliver all 59 P0 requirements through a focused implementation.
- Maintain explicit module ownership and a path to selective independent scaling.

Real-money processing, settlement, refunds, wallets, escrow, KYC, partial payments, automated recurrence and automated reminders are outside the MVP. Product priorities and later enhancements remain as defined in REQ-001.

## 2. Architecture alternatives

| Approach | Benefits | Costs and suitability |
|---|---|---|
| Conventional layered monolith | Simple deployment, local transactions, familiar framework | Business ownership can become diffuse and payment rules duplicated across services. Viable for a small application with weaker module boundaries. |
| Modular monolith (approved) | In-process interfaces, shared ACID transactions, explicit business ownership, straightforward testing and deployment | Shared failure and release boundary, limited independent scaling, requires enforcement of dependencies. Best fit for one developer and the approved workload. |
| Microservices | Independent deployments, scaling and team ownership | Network failure, distributed coordination, event publication and operational overhead. Separating fulfillment from cancellation complicates atomic correctness. Reconsider when independent release or scaling needs justify the cost. |

## 3. Approved technology stack

| Layer | Selection | Rationale |
|---|---|---|
| Language | Java 21 LTS | Mature runtime, typing and concurrency tooling |
| Backend | Spring Boot, Spring MVC | Transaction management, validation, HTTP and scheduled processing for the expected workload |
| Authentication | Spring Security | Server-side sessions, password protection and request security |
| Persistence | PostgreSQL | ACID transactions, row-level locks, conditional uniqueness, consistent aggregation and durable work |
| Data access | Spring Data JPA with selective explicit SQL | Routine persistence with precise control of critical locking and aggregation |
| Migrations | Liquibase | Versioned, repeatable schema evolution |
| Frontend | React, TypeScript, Vite | Typed interactive collector dashboard and responsive payer experience |
| Build | Maven | Reproducible Java dependency and build management |
| Background work | Spring scheduling and PostgreSQL | Recoverable simulation and timeout processing in the same deployment |
| Tests | JUnit, Testcontainers, Playwright | Domain, real database and browser verification |
| Observability | Actuator, Micrometer, structured logs | Health, latency, queue and failure visibility |
| Delivery | Docker, Docker Compose, GitHub Actions | Reproducible development, verification and single-host release |

Pin compatible Spring Boot, PostgreSQL and dependency versions during the engineering foundation task. Adopt supported versions and verify their compatibility then.

## 4. High-level system architecture

```mermaid
flowchart TB
    C["Collector"] --> CU["Collector dashboard"]
    P["Guest payer"] --> PU["Private payer experience"]
    subgraph Web["React and TypeScript · same origin"]
        CU
        PU
    end
    subgraph Backend["Spring Boot modular monolith"]
        S["Session authentication and authorization"]
        L["Payment-link validation"]
        A["Application use cases"]
        subgraph Domain["Domain modules"]
            I["Identity"]
            R["Participants and groups"]
            K["Collections"]
            F["Obligations and payments"]
            PL["Payment links"]
            Q["Reconciliation and reporting"]
            M["Reminders"]
        end
        subgraph Async["Background processing"]
            W["Durable work processor"]
            SIM["Payment simulator"]
            T["Timeout and recovery processor"]
        end
        S --> A
        L --> A
        A --> I & R & K & F & PL & Q & M
        W --> SIM
        SIM -->|Asynchronous result| F
        T -->|Resolve expired attempts| F
    end
    DB[("PostgreSQL · domain records, audit history and durable work")]
    CU -->|HTTPS and session| S
    PU -->|HTTPS and private link| L
    Domain <-->|Transactional persistence| DB
    W <-->|Claim and complete work| DB
    T -->|Discover expired attempts| DB
```

The same-origin React application serves separate collector and payer experiences. The backend owns validation and all state changes. HTTP requests and in-process module interfaces handle commands and reads. The worker runs independently of browser sessions. PostgreSQL is the authoritative store, including payment, audit and work-processing state. No external payment provider is required.

## 5. Domain modules and ownership

| Module | Responsibilities and owned data |
|---|---|
| Identity and access | Collector registration, authentication, sign-out, credential and session information |
| Participants and groups | Participant profiles and optional contact information, groups and memberships. Group edits preserve issued obligations. |
| Collections | Editable drafts, selection and preview, activation coordination, immutable activated title, amount, due date and associations |
| Obligations and payments | Issued obligations, eligibility, pending attempts, accepted payments, cancellation, manual reversal, reference uniqueness, timeout transitions and business result-processing history |
| Payment links | Link credentials, scope, revocation, replacement history and capability validation |
| Payment simulation | Durable scheduled simulation instructions, stable result identities and outcomes, recoverable claims, delivery scheduling and technical processing diagnostics |
| Reconciliation and reporting | Read-only models and queries for totals, filters, history and dashboard, derived from authoritative owned records |
| Reminders | Individual preparation, final copy eligibility and content generation. No independent delivery or P0 reminder history store. |

```mermaid
flowchart TD
    A["Web and application use cases"]
    I["Identity and access"]
    R["Participants and groups"]
    C["Collections"]
    F["Obligations and payments"]
    L["Payment links"]
    S["Payment simulation"]
    Q["Reconciliation and reporting"]
    M["Reminders"]
    A --> I & R & C & F & L & S & Q & M
    C -->|Current roster| R
    C -->|Issue obligations| F
    C -->|Issue links| L
    L -->|Obligation lookup| F
    S -->|Deliver result| F
    Q -->|Cycle facts| C
    Q -->|Financial facts| F
    Q -->|Participant information| R
    M -->|Eligibility| F
    M -->|Current link| L
    M -->|Purpose and due date| C
```

Arrows identify permitted interface dependencies. Application-level orchestration coordinates initiation with simulation work and activation with obligation and link issuance in a shared database transaction. Simulation does not own fulfillment. The obligations and payments module is the sole writer of financial state. Within that module, separate domain components can manage attempt, obligation and payment lifecycles.

Use packages by business capability, internal repositories, explicit module interfaces and automated dependency checks. Permit controlled read-only cross-module reporting queries. Avoid direct writes to another module's records. Mandatory business audit data commits with its owning operation.

## 6. Business invariants

An obligation represents a participant's issued debt. An attempt represents one simulated initiation and its outcome. A payment record represents accepted full fulfillment. A pending or failed attempt contributes zero to collected totals and leaves an otherwise eligible obligation payable.

The implementation must enforce the following conditions:

- Exactly one issued obligation per selected participant in an activated cycle. Drafts have no issued obligations or payable links.
- Activated cycle title, uniform amount, due date and participant and cycle associations are immutable. Later roster changes apply to future cycles. Prior-cycle debts remain independent.
- All accepted payments match the full positive issued amount. Use exact monetary arithmetic (integer paise for the proposed INR-only MVP).
- At most one active successful payment per obligation across all channels. Paid and cancelled states are mutually exclusive.
- At most one unresolved pending simulated attempt per obligation. Repeated initiation retains its identity, initiation time and original deadline.
- Finalized attempts preserve their terminal outcome. Each accepted simulated payment has a unique reference independent of its timestamp.
- Optional external UPI references are trimmed and compared exactly, preserving case. Blank normalized values are absent. Active nonblank references are unique per collector across cycles.
- Cancellation requires an unpaid obligation, actor, timestamp and reason, and is irreversible. Cancelled obligations remain historical and outside active totals.
- Only active manual records may be reversed with a mandatory reason. Original records remain visible and reversal releases the active reference association.
- Eligibility, accepted state changes and mandatory history remain consistent across errors and restarts.

## 7. Transaction boundaries and consistency strategy

Use PostgreSQL READ COMMITTED for ordinary operations with explicit locks and database integrity constraints. Use a single consistent read snapshot for totals and matching breakdowns, or REPEATABLE READ for multi-query reporting.

Every mutation must establish authorization and ownership. For competing operations, serialize on a common obligation-level lock and recheck the committed state after acquiring the relevant locks. Use a consistent lock acquisition order for initiation, result acceptance, link revocation/regeneration, manual confirmation, cancellation, timeout and manual reversal. Finalize the detailed order during database design. Keep transactions short and avoid external calls while holding financial locks.

Database constraints are the final safeguard against duplicate active successful payments per obligation, multiple unresolved pending attempts per obligation, duplicate active normalized UPI references per collector and duplicate obligations on activation. Include ownership and association integrity constraints. Constraint conflicts must roll back affected business changes and translate into domain-level rejections. Use a safe transaction boundary for recording required rejected-result history if the original transaction aborts. Retry bounded transient database failures; business rejection is terminal for that operation.

| Operation | Atomic changes and guarantee |
|---|---|
| Activation | Lock draft, validate reviewed selection, issue obligations and links, freeze metadata, activate. A repeated or concurrent activation returns the existing result without duplicates. Failure rolls back issuance. |
| Initiation | Validate current link, lock obligation, resolve any expired pending attempt, check eligibility and reuse unresolved attempt or persist a new pending attempt plus durable work. |
| Result processing | Lock obligation and attempt, evaluate time and eligibility, record delivery disposition, and commit outcome, fulfillment and accepted payment together when applicable. |
| Manual confirmation | Verify selected obligation and ownership, amount, method, payment date and optional reference, then atomically record the manual payment and fulfillment. |
| Cancellation | Lock obligation, recheck unpaid status, record irreversible cancellation and actor, timestamp and reason. |
| Manual reversal | Verify active manual record, lock obligation and payment, record reversal details, remove active fulfillment and release reference in one transaction. |
| Link revocation or replacement | Coordinate link validity and initiation under the common lock discipline. Atomically invalidate old credentials and issue a replacement for an eligible obligation when requested. |
| Timeout | Resolve an expired unresolved attempt with a terminal timeout reason under the same business lock protocol. |
| Dashboard | Read a coherent snapshot of obligations, active payments and cancellation history using one IST date. |

PostgreSQL provides [row-level locking](https://www.postgresql.org/docs/current/explicit-locking.html), [partial uniqueness](https://www.postgresql.org/docs/current/indexes-partial.html) and [transaction isolation](https://www.postgresql.org/docs/current/transaction-iso.html) suitable for these guarantees.

### 7.1 Activation and eligibility

Collectors configure a draft with a title, group, selected participants, uniform amount and due date. Display a preview before activation, and validate the selection and terms again under the draft lock. Preserve the reviewed selection and refresh the preview if a relevant change makes it invalid. Activate in one transaction and make individual links available after commit.

A past due date is valid. Overdue begins at midnight IST on the day after the due date. Earlier obligations can still be paid late. Derive Outstanding and Overdue from unpaid, uncancelled state and the current IST date. A scheduled overdue transition is unnecessary.

### 7.2 Concurrent payment and cancellation

```mermaid
sequenceDiagram
    participant O as Online result
    participant M as Manual confirmation
    participant D as PostgreSQL
    O->>D: Lock obligation
    M->>D: Request same lock
    Note over M,D: Wait for current transaction
    O->>D: Recheck deadline and eligibility
    O->>D: Accept result and create payment
    O->>D: Commit and release lock
    D-->>M: Lock acquired
    M->>D: Recheck eligibility
    D-->>M: Already paid
    M-->>M: Reject fulfillment
```

If manual payment commits first, later success for a still-pending attempt before its deadline fails with a rejection reason. If cancellation commits first, manual confirmation and simulated success cannot fulfill the obligation. If payment commits first, cancellation is rejected. Pending initiation alone neither pays nor reserves the obligation against manual payment or cancellation.

Cancellation remains available during a pending attempt. A valid link shows cancelled status without allowing payment. A mistaken cancellation requires a new collection or obligation issued through a new cycle. The attempt remains subject to the original timeout and eligibility rules.

### 7.3 Manual correction

Capture amount, collector-entered payment date, cash or external UPI method, optional supplied reference, recording collector and recorded timestamp. Require explicit confirmation against an eligible obligation.

Reversal preserves the original manual record and adds actor, timestamp and reason. It restores unpaid status, calculated using the current IST date, and releases the reference atomically. Re-recording against the correct obligation is a separate collector action. Simulated payments cannot be manually reversed.

For example, `ABC123` and ` ABC123 ` conflict within one collector account, while `abc123` is distinct. A reversed reference can be reused if no other active record claims it. Concurrent submissions for different obligations require database uniqueness even though they acquire different obligation locks.

### 7.4 Link changes and reminders

Revocation immediately blocks subsequent access and new initiation through the old credential. Coordinate the final validity check with initiation so a stale check cannot authorize an attempt after revocation. An already initiated attempt retains its original deadline and may succeed if eligible. Regeneration creates a distinct credential for the same eligible obligation. A replacement exposes current status and applicable recorded outcome.

Prepare individual reminders with purpose, amount, due date and current valid link. Recheck ownership, unpaid and uncancelled status and validity of the exact link at copy time. If a link was revoked, prepare content with a valid replacement before copying. Anvaya cannot control subsequent manual sharing or prove external delivery.

## 8. Asynchronous processing

| Approach | Reliability | Complexity and testability | Fit |
|---|---|---|---|
| In-memory timers and tasks | Volatile across process failure without persistence | Easy initial tests, insufficient restart recovery | Insufficient alone |
| PostgreSQL-backed work (approved) | Atomic attempt and work creation, recoverable claims, repeat delivery | Polling, claim recovery and cleanup required, testable with actual PostgreSQL | Appropriate for MVP |
| Kafka | Durable broker, replay and independent consumers, database effect still requires coordination | Broker operation, publishing consistency, partition and offset handling, additional test environments | Defer until measured need |

Kafka's [delivery semantics](https://kafka.apache.org/41/design/design/) explain coordination with external storage. A broker alone cannot ensure exactly-once database business effects.

```mermaid
sequenceDiagram
    actor P as Payer
    participant A as Anvaya
    participant D as PostgreSQL
    participant W as Simulation worker
    P->>A: Initiate simulated payment
    A->>D: Lock and validate link and obligation
    alt Existing unresolved pending attempt
        D-->>A: Original attempt and deadline
    else New eligible attempt
        A->>D: Persist attempt and durable simulation work
        A->>D: Commit
    end
    A-->>P: Pending status
    Note over P,W: Browser may close
    W->>D: Claim eligible work and commit claim
    W->>A: Deliver stable simulated result
    A->>D: Validate and commit business outcome and history
    W->>D: Complete claim after successful processing
    P->>A: Reopen valid link
    A-->>P: Current obligation and attempt outcome
```

### 8.1 Durable processing guarantee

The guarantee is **at-least-once delivery with exactly-once business effect** for eligible accepted results. Delivery may repeat. Finalized attempts and uniqueness safeguards prevent additional payment records or state changes.

Persist simulation work with the attempt, including deterministic outcome, stable result identity and scheduled availability. Technical retries reuse the original work outcome and identity. Deliberate conflicting-result tests create separately identifiable deliveries for the same attempt. Distinguish result identity from individual delivery occurrences for traceability.

A worker claims eligible work in a short transaction using recoverable claims (for example, a lease with expiry and claim ownership). Commit the claim before financial processing. Do not hold queue-claim database locks during result acceptance. PostgreSQL supports queue-style claims with [SKIP LOCKED](https://www.postgresql.org/docs/current/sql-select.html). This is suitable for queue consumption, while financial state uses the common business lock discipline.

Complete processing only after its business transaction commits, using claim ownership to guard acknowledgment. A crash between commit and acknowledgment permits redelivery. Bounded technical retries and backoff retain the stable result identity and original attempt deadline. Recover expired claims, monitor age and failures, and retain diagnosable work if retry processing is exhausted. Final claim, lease and scheduling design belongs to the database design task.

### 8.2 Idempotent result handling

Under the relevant business locks, resolve the original attempt and obligation, read the authoritative time, and apply the following rules. Record the delivery and its disposition within the business transaction.

| Current condition | Result effect |
|---|---|
| Already terminal | Preserve outcome and trace duplicate, late or conflicting delivery |
| Pending at or after deadline | Finalize timeout failure and trace the delivery |
| Pending before deadline, failure | Finalize failure, no payment record |
| Pending before deadline, success, eligible obligation | Finalize success and create one accepted full payment |
| Pending before deadline, success, already paid or cancelled | Finalize failed attempt with rejection reason, preserve obligation state |

An eligible retry after terminal failure has a distinct attempt identity and deadline. A late result for a previous attempt can never fulfill a retry by association. Accepted simulated payments receive unique references and recorded timestamps, which may coincide.

### 8.3 Timeout and recovery

Persist the authoritative initiation timestamp and deadline of five minutes. Evaluate PostgreSQL wall-clock time **after acquiring the relevant business locks**. A transaction-start timestamp, enqueue time or browser time cannot establish acceptance after a long lock wait. PostgreSQL distinguishes actual wall-clock time from [transaction-start time](https://www.postgresql.org/docs/current/functions-datetime.html).

An unresolved attempt fails at the deadline. Accept success only at a protected transition strictly before it, effective upon successful commit. Use a periodic timeout processor, deadline checks in result handling and on-access resolution during status retrieval or initiation. Restart recovery resolves expired attempts without extending their original window. The scheduler may persist the failure later if the system is unavailable, but eligibility expires at the persisted deadline.

| Failure | Recovery |
|---|---|
| Crash before initiation commit | No pending attempt or orphan work |
| Crash after initiation commit | Durable work remains available |
| Crash after claim, before financial effect | Expired claim is recoverable |
| Crash after result commit, before acknowledgment | Repeat delivery preserves the committed business effect |
| Database outage or unavailable worker beyond deadline | Recover expired attempt as failed; later results are traceable |
| Result waits for lock across deadline | Timeout takes precedence for still-pending attempt |
| Browser closes or loses connection | Persisted attempt continues and can be retrieved with valid link |

A success decided at 04:59 after initiation may be accepted if eligible. At 05:00 an unresolved attempt times out. An outcome queued at 04:59 and evaluated after 05:00 is late. The browser may poll current status while open; reopening recovers the authoritative state.

## 9. Reconciliation and totals

Calculate from issued obligations and active successful payment records using a single coherent snapshot and one IST date. No independently maintained monetary counters are required.

| Measure | Calculation |
|---|---|
| Active expected | Sum of amounts of uncancelled issued obligations |
| Collected | Sum of active successful payments for those obligations |
| Outstanding | Unpaid, uncancelled amounts, including Overdue; equivalently expected minus collected |
| Overdue | Unpaid, uncancelled amounts whose due date has passed in IST |
| Historical cancelled | Sum of cancelled obligation amounts, separately displayed |
| Completion | Collected / active expected × 100 if expected is positive; otherwise N/A |

Pending and failed attempts and reversed payments contribute zero collected value. Draft previews have projected totals and no completion rate. Outstanding status excludes Overdue even though the outstanding amount includes both.

For ten obligations of ₹500 with six paid, expected is ₹5,000, collected ₹3,000 and outstanding ₹2,000. After the shared due date all ₹2,000 outstanding is overdue. Cancelling one unpaid obligation reduces expected to ₹4,500 and outstanding and overdue to ₹1,500. Cancelling all four unpaid obligations in the original example yields 100% completion with ₹3,000 active expected. An entirely cancelled cycle has zero active amounts and N/A completion.

## 10. Authentication, authorization and trust

### Collector authentication and isolation

Use Spring Security sessions with unique email registration, adaptive password hashing (Argon2id or bcrypt), secure HTTP-only cookies, suitable SameSite policy, CSRF protection, HTTPS, session invalidation on sign-out and login rate limiting.

Derive the collector identity from authenticated server context. Enforce owner-scoped queries and commands for every parent, nested resource, history, reporting and link-management operation. Validate ownership at application boundaries and protect associations with database constraints. Test two independent collector accounts including guessed internal identifiers and cross-account reference queries. Database row-level security is a possible additional safeguard once guest and worker role policies are understood.

### Private payer capability

Generate opaque cryptographically secure random credentials with at least 128 bits of entropy (prefer 256 bits). Scope each to one obligation and validate on every privileged payer request. Keep a lookup digest and recoverable encrypted token for authorized collector redisplay and copying. Use established authenticated encryption, such as AES-GCM through standard cryptographic libraries, with appropriate nonce handling and keys managed separately from database records and source control. Design key rotation and recovery in the security task.

Expose only necessary collector identity, collection title, abbreviated participant name or appropriate short label, amount, due date, obligation status and applicable attempt outcome. Exclude contacts and unrelated records. Invalid, revoked and manipulated links disclose no obligation information. Use restrictive referrer policy, sensitive-response cache controls and avoid unnecessary third-party scripts. Redact link secrets from access logs, traces, errors and application and operational logs.

Possession of an otherwise valid link permits access to its limited request. A forwarded valid link therefore carries that capability. Revocation and regeneration mitigate accidental disclosure.

### Simulation trust boundary

The browser may initiate and retrieve status. The server establishes attempt identity, amount, ownership, deadline and outcome acceptance. A payer cannot declare success or supply an authoritative payment reference or acceptance timestamp. Only trusted internal simulation delivery enters the result processor. Configure controlled success, failure, delay, repeat and conflict scenarios server-side in isolated test or demonstration environments. A public arbitrary-result endpoint is unnecessary.

External manual payments are collector-confirmed records. Anvaya does not independently verify external transfers. All demonstration processing is simulated.

## 11. Testing and acceptance strategy

- Domain tests cover the state transitions, eligibility, full-amount rules, reference normalization, IST boundary, cancellation, reversal and totals.
- PostgreSQL integration tests use Testcontainers to verify migrations, constraints, transaction rollback, locks, work claiming, isolation and aggregation using the real database.
- Concurrency tests coordinate competing transactions explicitly. Cover concurrent activation, repeated initiation, duplicate success, online versus manual fulfillment, payment versus cancellation, result versus timeout including lock waits, late success versus retry, reference collision across obligations and reversal versus reuse, and link revocation versus initiation.
- Failure injection covers interrupted initiation, crash after claim, failure during result acceptance, crash after commit before acknowledgment, restart across deadline and durable recovery.
- Security tests attempt cross-collector reads and writes, manipulated links, old-link access, session sign-out, untrusted result submission and inappropriate exposure in payer views and logs.
- Playwright tests cover all nine approved user journeys, browser interruption, reopening links, reminder eligibility changes, mobile and desktop viewports, keyboard navigation, labels and status feedback independent of color.
- Verify all 47 P0 functional and 12 P0 non-functional criteria in REQ-001 Section 14 before MVP acceptance.

Performance target from NFR-008 is at least 95% of common interactive operations within two seconds with 100 participants, 12 cycles and five simultaneous users. Measure asynchronous result latency separately. Use representative fictional or redacted data. These scenarios and thresholds are proposed validation plans; no implementation results have been measured.

## 12. Observability

Use structured logs, correlation identifiers, internal operation and attempt identifiers, reason categories, timing and retry diagnostics. Exclude passwords, cookies, link tokens, participant contact information and sensitive financial details from logs, traces and metrics labels.

Measure HTTP latency and errors, queue depth and oldest work age, delivery delays, claim recovery, timeouts, rejected outcomes, duplicate and conflicting deliveries, database connection usage, lock waits and deadlocks. Expose health and readiness with restricted operational access. Report impossible business states with read-only integrity diagnostics; investigate discrepancies without silently altering records.

Mandatory business history remains durable in PostgreSQL and distinguishes attempt identity, initiation and deadline, accepted payment, result disposition, reversal and cancellation with applicable actors, timestamps and reasons. Operational logs are supplementary.

## 13. Deployment

```mermaid
flowchart TB
    B["Collector and payer browsers"]
    TLS["HTTPS reverse proxy"]
    subgraph Host["Initial single deployment host"]
        A["Spring Boot container · React assets, API and workers"]
        D[("PostgreSQL container")]
        V[("Persistent database volume")]
    end
    B -->|HTTPS| TLS
    TLS --> A
    A -->|Private database connection| D
    D --> V
```

Use Docker Compose locally and initially on one host. Package React static assets with Spring Boot for same-origin delivery. Protect database access on a private network, persist data outside application containers and keep deployment secrets separate from source control. A managed PostgreSQL instance is a viable hosted alternative.

Use GitHub Actions to type-check and build the frontend, compile Java, run domain and PostgreSQL integration tests including Liquibase migration verification, execute security, concurrency and end-to-end checks, build a versioned image and release through an explicit deployment step. Validate migration compatibility before deployment and verify worker recovery on restart.

Local, CI and demo environments serve separate purposes. Persistent state across restart is P0. Backup recovery capability is P1 under NFR-013. Single-host failure can cause downtime. Independent failover and disaster recovery require later operational investment.

## 14. Risks and mitigations

| Risk | Mitigation | Residual trade-off |
|---|---|---|
| Duplicate payment or inconsistent cancellation | Shared writer, transaction locks and integrity constraints | Contention on the same obligation |
| Isolation failure | Owner-scoped commands and reads, association safeguards, negative tests | Cross-module reads must remain disciplined |
| Link disclosure | Random tokens, authenticated encryption, logging controls and immediate revocation | Valid forwarded links provide limited guest authority |
| Deadline extended by delay | Persist deadline, wall-clock evaluation under lock, sweep and on-access resolution | Queue delay consumes the acceptance window |
| Partial business transition | Atomic commits, fault injection and retry safety | Transaction failures require careful domain error handling |
| Inconsistent totals | Snapshot-consistent authoritative aggregation | Query work grows with data volume |
| Queue backlog or abandoned claim | Durable outcome and identity, recoverable leases, monitoring | Polling and database maintenance |
| Module coupling | Internal persistence and interface dependency tests | Discipline within shared process |
| Single host failure | Persistent storage and future tested backups and failover | No initial high availability |
| Scope expansion | Prioritize P0 and defer infrastructure | Later enhancements require separate validation |

External receipt accuracy depends on collector verification. Missing references prevent reliable detection of distinct real-world transfer duplicates. Simulation validates workflow behavior only; real-money settlement reliability remains outside the MVP.

## 15. Future scalability and deferred technologies

| Technology | Adoption criteria |
|---|---|
| Kafka | Multiple independent event consumers, meaningful event volume or replay needs that exceed database-backed processing. Use transactional outbox and idempotent consumers if adopted. |
| Redis | Measured cache bottleneck or shared-session requirement across instances. Preserve PostgreSQL as financial authority. |
| gRPC | Independently deployed services with demonstrated internal RPC needs. Existing modules use in-process interfaces. |
| Kubernetes | Multiple independently operated workloads, scheduling and availability needs beyond simpler hosting. |
| Event sourcing | Evidence of a need for reconstructing arbitrary historical states beyond preserved business history. |

Start with the approved single deployment. Scale PostgreSQL queries and indexing based on measured latency, then consider separately executing workers from the same artifact or multiple backend instances with shared session persistence. Simulation adapters, notification delivery and reporting or export are potential extraction candidates. Keep authoritative obligation and payment acceptance together unless a compelling requirement warrants redesigning consistency guarantees.

P1/P2 product capabilities, recovery and availability improvements follow the approved prioritization.

## 16. Approved architecture decision record

All nine decisions were approved by the product owner during architecture review.

| ID | Alternatives | Approved decision and rationale | Trade-off |
|---|---|---|---|
| ADR-001 | Layered monolith, modular monolith, microservices | Modular monolith. Explicit boundaries and shared ACID transactions fit solo delivery. | Shared release and failure boundary |
| ADR-002 | Independent obligations and payment ownership, unified domain | Unified obligation and payment consistency boundary. Fulfillment, cancellation and correction compete over the same state. | Larger central module with internal discipline |
| ADR-003 | Optimistic concurrency, row locks, serializable transactions, distributed locks | PostgreSQL row-level locks and database integrity constraints. Serialize identifiable conflicts and enforce uniqueness across transactions. | Lock waits and careful acquisition order |
| ADR-004 | In-memory processing, durable PostgreSQL work, Kafka | Durable database-backed asynchronous processing with stable outcomes and identities, recoverable claims and at-least-once delivery with exactly-once business effect. | Polling latency and maintenance |
| ADR-005 | Browser timer, scheduler-only expiration, persisted deadline | Persisted authoritative five-minute deadline evaluated using PostgreSQL wall clock after relevant locks. | Processing delay consumes window |
| ADR-006 | Server sessions, JWT, external identity provider | Server-side Spring Security sessions, mandatory collector-scoped authorization and database ownership safeguards. | Shared sessions may later be needed for multiple instances |
| ADR-007 | Self-contained signed links, hash-only random links, recoverable opaque credentials | Revocable opaque links with protected authenticated encryption for authorized retrieval. Immediate revocation and copying remain possible. | Secure key custody and rotation |
| ADR-008 | Stored counters, async projections, direct aggregation | Direct snapshot-consistent aggregation. Avoid balance drift at MVP workload. | Queries may become more costly with growth |
| ADR-009 | Separate frontend hosting, same-origin application, independent services | Same-origin React and Spring Boot deployment with preferred stack, Java 21 LTS and PostgreSQL. Simplifies browser security and operations. | Coordinated frontend and backend releases |

## 17. Remaining design dependencies

- Domain design — refine aggregates, module interfaces, state transitions, cancellation, reversal and pending-attempt eligibility.
- Database design — specify logical data structures, integrity and ownership constraints, lock acquisition order, transactional error handling, precise deadline and claim semantics, indexes and read snapshots.
- API design — define authentication and guest interfaces, idempotent responses, domain rejections, polling, reminder copying and error conventions.
- Security design — specify credential storage, token generation and authenticated encryption, key management, session policies, ownership enforcement, log redaction and guest protections.
- Engineering foundation — pin compatible versions, establish project structure, build, Liquibase, Docker and CI, and verify tool compatibility.
- Implementation and validation — cover the complete approved P0 acceptance suite, including measured performance, recovery and concurrency behavior.

These are detailed design and implementation dependencies. The approved decisions above establish the architecture baseline.

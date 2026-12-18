# ARCH-002 — Domain model and database design evidence

**Lifecycle stage** — Design (domain and relational schema).  
**Deliverable** — Version 1.0, Approved.  
**Inputs** — [DISC-001](../../docs/discovery/problem-understanding.md), [REQ-001](../../docs/requirements/product-requirements.md), [ARCH-001](../../docs/architecture/high-level-architecture.md).

## Objectives

Translate approved product and architecture rules into a normalized PostgreSQL model, explicit module and entity lifecycles, financial concurrency safeguards, durable asynchronous processing and a traceable validation plan suitable for the modular monolith.

## Codex contributions

In the proposal interaction Codex inspected the repository, read the three baseline documents and reviewed primary PostgreSQL documentation on constraints, partial indexes, transaction isolation, locking, wall-clock time, string functions and queue claiming. It proposed eight existing modules, twelve relational tables, Mermaid domain and ER diagrams, critical illustrative SQL, six lifecycle diagrams, an obligation-first lock protocol, recoverable work claims, consistent reconciliation and forty database test scenarios. It explained trade-offs and identified open design decisions, particularly eligibility of pending simulated success after manual payment and reversal. The proposal was presented in chat for human review.

During finalization Codex incorporated the explicit approval and refinements into repository Markdown, reconciled the schema and transaction descriptions, and extended the planned validation matrix to 46 scenarios. The document includes a narrow database safeguard for activated cycle terms and retains the distinction between structural constraints and locked cross-table business transitions.

## Alternatives and human decisions

| Decision | Alternatives reviewed | Approved outcome |
|---|---|---|
| DD-001 | Numeric keys or UUID ordinary keys | BIGINT identities with selective UUIDs and exact future API precision |
| DD-002 | Duplicated terms/counters or direct derivation | Immutable cycle terms inherited by obligations, direct totals |
| DD-003 | Discard or retain reviewed selection | Retain frozen roster |
| DD-004 | Current profile name or historical issued name | Immutable issued name plus participant identity, no contact snapshot |
| DD-005 | Multiple links or linear replacement | One unrevoked link and linear history |
| DD-006 | Full trigger-based state machine or constraints plus domain locks | Constraints, locked transitions and narrow immutable-cycle safeguard |
| DD-007 | Invalidate pending attempt after payment or re-evaluate eligibility | Accept eligible result before original deadline after valid reversal |
| DD-008 | Unbounded processing or bounded leases/retries | Configurable five claims, 30-second lease and bounded backoff/batches |
| DD-009 | Email case-sensitive or canonical identity | Case-insensitive canonical identity |
| DD-010 | Platform-dependent trim or explicit shared policy | Exact Unicode whitespace set, case/internal characters preserved |

The product owner explicitly approved all ten decisions and the eight-module, twelve-table design. The detailed rationale is in the [approved decision record](../../docs/architecture/domain-model-and-database-design.md#12-approved-domain-design-decisions).

## Significant refinements after review

- Durable manual request UUID with collector-scoped uniqueness across accepted manual records, including reversed records. Matching replay returns the original record; changed details conflict. A fresh intentional confirmation uses a new identity.
- Separate received outcome, delivery classification and financial disposition. Use stable identity and committed delivery history to distinguish duplicates, conflicts and late results, including duplicate success previously rejected due to manual payment.
- Clear recoverable encrypted token material and key ID atomically on revocation while preserving digest and lineage. Active links require recoverable protected material.
- Preserve exact integer paise and BIGINT identities in subsequent API design, with overflow-safe arithmetic.
- Add six planned scenarios for historical name preservation, pending success after manual reversal, replay after reversal, conflicting request reuse, duplicate rejected success and revoked credential material removal.

The approved architecture remains a modular monolith with PostgreSQL-backed simulation, explicit local transactions and at-least-once delivery with exactly-once business effect.

## Model and reasoning effort

| Interaction | Model | Reasoning effort |
|---|---|---|
| Initial domain and database design | GPT-6.3 Astra | High |
| Design refinement and finalization | GPT-6.2 Sol | High |

## Final deliverable

- [Approved domain model and database design](../../docs/architecture/domain-model-and-database-design.md)

## Validation and remaining dependencies

The 46 scenarios are proposed tests, not results. No application code, executable migration, API contract, database execution, concurrency test or performance measurement was produced. No screenshots, usage metrics or session links are claimed. Subsequent tasks cover API contracts, security and key management, engineering foundation/version selection and actual implementation and acceptance testing.

## Visual evidence

- [Initial domain and database design](screenshots/ARCH-002-01-database-design.png)
- [Design review and approved decisions](screenshots/ARCH-002-02-design-decisions.png)
- [Final design deliverable and verification](screenshots/ARCH-002-03-finalization.png)

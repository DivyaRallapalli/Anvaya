# PLAN-001 — Implementation Plan

**Product:** Anvaya  
**Version:** 1.0  
**Status:** Approved  
**Date:** 22 December 2026

## 1. Governing baseline and delivery approach

- [DISC-001](../discovery/problem-understanding.md) establishes the target workflow and unvalidated product hypotheses.
- [REQ-001](../requirements/product-requirements.md) governs product behavior, priorities, thirteen resolved decisions and all 59 P0 acceptance criteria (§14).
- [ARCH-001](../architecture/high-level-architecture.md) governs the approved stack, eight-module modular monolith and single-host delivery.
- [ARCH-002](../architecture/domain-model-and-database-design.md) governs the twelve-table schema, authoritative facts, transaction protocols, constraints and 46 DB validation scenarios.
- [ARCH-003](../architecture/api-contracts-and-security-design.md) and [OpenAPI 3.1](../architecture/openapi.yaml) govern the HTTP/security boundary, exact serialization, 38 operations and 38 API validation scenarios (API-038 concerns P1 recovery).

The baseline is documentation-only. Establish reproducible tooling first, then deliver small collector and payer slices with persistence, HTTP, React and tests together. Use controlled internal interfaces as dependencies mature. Each exposed operation must conform to the approved contract, including full required response fields and safe errors. Stage incomplete functionality behind development-only integration boundaries until dependencies are complete. Keep the UI same-origin and feature-integrated throughout. Every task ends with human review before staging and committing.

## 2. Roadmap and dependency order

Execute the numbered tasks in order for a solo developer. Dependencies below are direct prerequisites; gates are cumulative. Keep changes within one reviewable task and split follow-up fixes into focused interactions when needed.

```mermaid
flowchart TD
  T01[IMP-001 Toolchain] --> T02[IMP-002 Persistence]
  T01 --> T03[IMP-003 HTTP and UI foundations]
  T02 --> T04[IMP-004 Identity]
  T03 --> T04
  T04 --> T05[IMP-005 Participants]
  T05 --> T06[IMP-006 Groups]
  T06 --> T07[IMP-007 Drafts]
  T04 --> T08[IMP-008 Link credentials]
  T07 --> T09[IMP-009 Activation]
  T08 --> T09
  T09 --> T10[IMP-010 Status and reports]
  T10 --> T11[IMP-011 Guest and link management]
  T10 --> T12[IMP-012 Manual confirmation]
  T12 --> T13[IMP-013 Reversal and cancellation]
  T11 --> T14[IMP-014 Initiation and timeout]
  T13 --> T14
  T14 --> T15[IMP-015 Durable results]
  T15 --> T16[IMP-016 Reminders]
  T16 --> T17[IMP-017 MVP acceptance]
  T17 --> T18[IMP-018 Deployment and release]
```

Tasks use OpenAI Codex. Model recommendations are planning choices, conditional on availability in the Codex model picker. Use GPT-6.2 Sol (the model documented in previous design evidence) for implementation, Low for straightforward bounded wiring, Medium for moderate integration, High for coupled financial/security invariants and fault analysis. Complexity is relative to this project (S/M/L); L tasks may use multiple focused interactions and commits while keeping their acceptance boundary intact. Use targeted Codex reviews and debugging within each task; escalate reasoning when a reproducible failure needs deeper analysis.

## 3. Engineering tasks

### IMP-001 — Reproducible engineering foundation

- Objective/dependencies — Establish local and CI build baseline; none.
- Requirements — NFR-012 (enabler); all P0 indirectly.
- Modules/tables/API — All module package boundaries; no domain tables or public API operations yet.
- Scope/deliverables — Choose compatible pinned versions for Java 21 LTS, Spring Boot/MVC/Security, Maven, PostgreSQL, Liquibase, Spring Data JPA, React/TypeScript/Vite, Node/package manager, JUnit/Testcontainers/Playwright, Docker/Compose and GitHub Actions. Establish repository layout, wrappers/lockfiles, local profiles, same-origin development routing, starter application, database container and browser smoke test. Document actual startup/build/test commands and CI checks in README and AGENTS once established. Set up module dependency checks and safe ignored local configuration.
- Tests/acceptance — Fresh checkout starts app and database with documented commands; frontend type-check/build, backend compile/unit smoke, real PostgreSQL container connectivity, browser startup and local CI-equivalent checks pass. Record actual GitHub Actions execution separately when available. No version or command is assumed by this plan.
- Exclusions — Hosting and domain features.
- Complexity/model — M; GPT-6.2 Sol Medium for compatibility and reproducibility.

### IMP-002 — Versioned database and persistence foundation

- Objective/dependencies — Establish schema integrity on real PostgreSQL; IMP-001.
- Requirements — NFR-002, NFR-006, NFR-007, NFR-012.
- Modules/tables/API — All twelve ARCH-002 tables; no endpoints.
- Scope/deliverables — Create dependency-ordered Liquibase changesets for collector, participant, participant_group, group_membership, collection_cycle, cycle_selection, payment_obligation, payment_link, payment_attempt, payment_record, result_delivery and simulation_work. Implement approved types, composite ownership FKs, constraints, conditional unique indexes, immutable cycle safeguard, indexes and explicit reference collation/canonicalization. Separate migration/runtime privileges and document migration validation and safe upgrade strategy. Keep entity/repository implementation with owning slices.
- Tests/acceptance — Clean apply and repeat apply, schema introspection, constraint rejection, rollback/transaction-abort behavior, DB-032 and relevant direct integrity checks from ARCH-002 §11; validate fixture upgrade from any existing baseline. No ORM schema auto-mutation; all approved tables/constraints present and migrations reproducible.
- Exclusions — Application state machines, backup recovery.
- Complexity/model — L; GPT-6.2 Sol High for relational invariants and migrations.

### IMP-003 — HTTP contract and React foundations

- Objective/dependencies — Establish shared transport and accessible UI primitives; IMP-001.
- Requirements — NFR-009, NFR-010, NFR-011, NFR-004 (enabler).
- Modules/tables/API — Application boundary across modules; no new tables; shared conventions for all 38 operations.
- Scope/deliverables — OpenAPI 3.1 validation and operation coverage checks in CI; explicit DTO mapping, strict JSON decoding and bounded request/pagination validation, Problem Details and request correlation. Implement precision-safe TypeScript/Java representations, common route shell, accessible inputs, loading/error/status components and session-aware request handling. Establish same-origin routing and no sensitive browser caching.
- Tests/acceptance — Schema lint/reference resolution, exact BIGINT/aggregate round-trip, malformed/unknown keys, status/code and correlation tests, component/browser keyboard and responsive smoke. API-010, API-037 shared portions; no hypothetical public routes.
- Exclusions — Generic framework beyond needed primitives.
- Complexity/model — M; GPT-6.2 Sol Medium for typed boundary integration.

### IMP-004 — Collector registration and session security

- Objective/dependencies — Provide protected collector entry; IMP-002, IMP-003.
- Requirements — FR-001, FR-002, FR-003, NFR-001, NFR-002, NFR-004, NFR-009, NFR-012.
- Modules/tables/API — Identity and access; collector; getCsrf, register, signIn, signOut, getMe.
- Scope/deliverables — Canonical supported ASCII email, Argon2id with approved password policy/local blocklist, distinct development/production cookie profiles, session rotation and idle/absolute expiry, logout, CSRF bootstrap and refresh, security failure order, session-derived owner context, bounded rate limiting and safe telemetry. Registration/login/logout UI, protected navigation and expired-session UX.
- Tests/acceptance — DB-001; API-001–004 and authentication portions of API-006, API-031, API-034 and API-037; duplicate and concurrent registration, generic login errors, expired/signed-out/old sessions denied, unsafe requests require valid CSRF and permitted origin. Browser onboarding/sign-out against real backend.
- Exclusions — Account recovery; new identity provider.
- Complexity/model — M; GPT-6.2 Sol High for security chain and session lifecycle.

### IMP-005 — Participant profiles

- Objective/dependencies — Create and edit owned participants; IMP-004.
- Requirements — FR-005, NFR-002, NFR-005, NFR-009.
- Modules/tables/API — Participants and groups; participant; createParticipant, listParticipants, getParticipant, updateParticipant.
- Scope/deliverables — Validated name and optional contact fields, owner-scoped pagination/detail/update and collector screens/forms with clear errors and privacy-safe logging.
- Tests/acceptance — Unit/input tests; API-006–008 applicable parts; two-account access tests, null clearing and required-name rejection; browser create/view/edit with accurate persistence.
- Exclusions — Import, search, hard deletion.
- Complexity/model — S; GPT-6.2 Sol Low for standard validated CRUD with established guards.

### IMP-006 — Reusable group membership

- Objective/dependencies — Manage owned, reusable rosters; IMP-005.
- Requirements — FR-006, FR-007, FR-008, NFR-002.
- Modules/tables/API — Participants and groups; participant_group, group_membership, participant; createGroup, listGroups, getGroup, listMembers, addMember, removeMember.
- Scope/deliverables — Group screens with paginated members; add/remove idempotently, lock group before modification, enforce exact ownership of both parents and no duplicate membership.
- Tests/acceptance — DB-002, DB-032–033; API-006–008; concurrent membership additions and repeated removal, cross-owner IDs rejected; roster can be used repeatedly; preservation of issued history verified in IMP-009.
- Exclusions — Group deletion/reassignment, bulk import.
- Complexity/model — S; GPT-6.2 Sol Medium for membership concurrency and parent scope.

### IMP-007 — Collection draft and reviewed preview

- Objective/dependencies — Create independent one-time/repeat drafts with accurate preview; IMP-006.
- Requirements — FR-007, FR-011, FR-012, FR-015, FR-057, NFR-002, NFR-006.
- Modules/tables/API — Collections, Participants and groups; collection_cycle, cycle_selection, group_membership, participant; createCollection, editDraft, previewCollection; draft aspects of listCollections/getCollection.
- Scope/deliverables — Draft form, current roster default or explicit saved subset, bounded selection, immutable source group, reviewed draft version, edit/preview with removed-member issues and exact projected totals. List/detail drafts using approved schemas.
- Tests/acceptance — DB-007, DB-038; API-010–012; stale version, removed selection, new members not silently included, valid past due date, empty draft preview cannot activate, exact arithmetic. Browser repeat creation after roster edit; no obligations or links in drafts.
- Exclusions — Automatic recurrence or participant-specific amounts.
- Complexity/model — M; GPT-6.2 Sol Medium for versioned selection and precise preview.

### IMP-008 — Private link credential service

- Objective/dependencies — Supply secure link issuance for atomic activation; IMP-004.
- Requirements — FR-018, FR-020, NFR-003, NFR-004, NFR-005.
- Modules/tables/API — Payment links; payment_link, payment_obligation; internal issuance/lookup/envelope interface supporting getPaymentLink and activation.
- Scope/deliverables — 256-bit opaque random tokens, SHA-256 digest, AES-256-GCM envelope with AAD, fresh nonce and key ID, separately provisioned active/previous keys, bounded collision handling, safe decryption failure and operator-only rotation with lock/recheck. Use protected credentials solely for authorized redisplay; redaction tests.
- Tests/acceptance — API-030, API-033; DB-046 credential-shape checks with fixtures; distinct credentials, tampered/missing key failures, interrupted re-encryption and unchanged digest/URL, revoked material excluded. Complete internal interface without independently issuing payable debts.
- Exclusions — Public key management, link expiry, backup restore.
- Complexity/model — M; GPT-6.2 Sol High for crypto lifecycle and leakage risks.

### IMP-009 — Atomic activation and issued obligations

- Objective/dependencies — Turn reviewed drafts into issued debts with initial links; IMP-007, IMP-008.
- Requirements — FR-007, FR-008, FR-012, FR-013, FR-014, FR-015, FR-018, FR-057, NFR-006, NFR-012.
- Modules/tables/API — Collections orchestrates Participants and groups, Obligations and payments, Payment links; collection_cycle, cycle_selection, participant, group_membership, payment_obligation, payment_link; activateCollection.
- Scope/deliverables — Group → cycle → selected participants in ascending order; validate reviewed version/current membership and nonempty selection, freeze terms and issued names, create exactly one obligation and link per selection, activate atomically, replay returns original issuance. UI review/confirm and issued count.
- Tests/acceptance — DB-003–007, DB-041; API-008, API-012–013; concurrent activation of ten selections creates ten obligations/links, rollback on partial failure, repeated activation after roster changes returns original result, frozen terms protected. End-to-end draft to activation; active detail/report navigation completed in IMP-010 before milestone demo.
- Exclusions — Editing activated terms, restoring cancelled obligations.
- Complexity/model — L; GPT-6.2 Sol High for cross-module atomicity and locking.

### IMP-010 — Obligation state and reconciliation views

- Objective/dependencies — Show coherent cycle dashboard and obligations; IMP-009.
- Requirements — FR-035, FR-036, FR-037, FR-038, FR-039, FR-040, NFR-006, NFR-009.
- Modules/tables/API — Obligations and payments, Reconciliation and reporting; collection_cycle, payment_obligation, payment_record, payment_attempt; listCollections, getCollection, listObligations, getObligation, getReconciliation (and complete draft read integration).
- Scope/deliverables — Owner-scoped read projections, derive status from cancellation and active payment, capture single IST date and coherent snapshot. Exact active expected/collected/outstanding/overdue/cancelled amounts and completion display; filter Outstanding separately from Overdue; no stored counters. Dashboard, cycle and obligation detail/status screens; targeted timeout hook completed in IMP-014. History endpoints follow owning write slices.
- Tests/acceptance — DB-034–036, DB-038; API-011, API-029; use valid fixtures for six-paid/four-unpaid, cancellation, reversal, all-cancelled N/A, IST midnight, coherent snapshot under concurrent changes. Live activated cycle and paid/overdue/cancelled fixture views match approved calculations.
- Exclusions — Cross-cycle payment filtering/export, advanced analytics.
- Complexity/model — M; GPT-6.2 Sol Medium for exact aggregation and read consistency.

### IMP-011 — Collector link management and read-only guest experience

- Objective/dependencies — Enable private share/revoke/replace and limited guest view; IMP-008, IMP-010.
- Requirements — FR-018, FR-019, FR-020, FR-021, FR-022, NFR-001–005, NFR-009, NFR-010.
- Modules/tables/API — Payment links, Obligations and payments, Collections; payment_link, payment_obligation, collection_cycle, collector, payment_attempt; getPaymentLink, revokePaymentLink, regeneratePaymentLink, getGuestPaymentRequest.
- Scope/deliverables — Obligation-first locks with exact link validation; atomic revoke/clear and expected-latest replacement with lineage. Collector sharing UI; isolated stateless guest security chain using explicit PaymentLink header, fragment extraction/removal, memory-only token and reopen guidance, minimal payer projection, no-store/referrer protections, generic invalid-link response. No initiation until IMP-014 is complete.
- Tests/acceptance — DB-026, DB-040, DB-046; API-005, API-009, API-027, API-030, API-035 and link-side API-026 on later integration; valid private request opens without registration, old link denied immediately, no contacts/other dues or leaked credentials, authenticated collector's cookie cannot authorize guest, concurrent replacement one successor. Paid/cancelled fixtures show status.
- Exclusions — Guest registration or configurable expiry.
- Complexity/model — L; GPT-6.2 Sol High for capability and chain isolation.

### IMP-012 — Manual payment confirmation and history

- Objective/dependencies — Record verified external cash/UPI receipts; IMP-010.
- Requirements — FR-021, FR-029, FR-030, FR-031, FR-032, FR-033, FR-038, FR-044, FR-045, NFR-006, NFR-007.
- Modules/tables/API — Obligations and payments; payment_obligation, payment_record, collection_cycle; confirmManualPayment, listPayments, getPayment.
- Scope/deliverables — Under obligation lock, enforce full amount/current eligibility, date/channel/reference constraints, exact Unicode White_Space trim and collector-scoped active uniqueness. Durable collector-scoped manual UUID includes reversed rows; compare original canonical details before eligibility on replay, translate collisions after rollback/fresh read. Confirmation and history UI: retain UUID on technical retry, after lost identity/uncertain response reconcile history and require explicit action.
- Tests/acceptance — DB-015–017, DB-038, DB-043–044; API-019, API-021–022, API-036; matching replay returns original (201 then 200), conflicting reuse deterministic 409, same reference across accounts permitted, duplicate/partial/overpayment rejected. Browser manual cash and UPI update dashboard.
- Exclusions — Real transfer verification, attachments, partial payments.
- Complexity/model — L; GPT-6.2 Sol High for financial idempotency.

### IMP-013 — Manual reversal and irreversible cancellation

- Objective/dependencies — Correct receipts and cancel unpaid dues with audit; IMP-012.
- Requirements — FR-021, FR-038, FR-044, FR-045, FR-046, FR-047, FR-048, FR-058, NFR-006, NFR-007, NFR-012.
- Modules/tables/API — Obligations and payments, Reconciliation and reporting; payment_obligation, payment_record, payment_attempt; reverseManualPayment, cancelObligation.
- Scope/deliverables — Obligation then target payment lock; reversal of active manual record only, reason/actor/timestamp retained, release reference on commit; separate new confirmation. Cancel unpaid only (pending attempt does not reserve debt), irreversible reason/audit, historical display. Totals/status refreshed and original replay after reversal preserved; confirmation and correction dialogs.
- Tests/acceptance — DB-013–014, DB-018–020, DB-034, DB-043–044; API-020, API-022–024; race both winning orders of manual payment/cancel and reversal/reference reuse, rejection of second/simulated reversal and cancellation of paid obligations, audit and recalculated totals. Browser correction with legitimate reference reuse and new cycle after mistaken cancellation. Simulated-race cases complete in IMP-015.
- Exclusions — Refund, simulated reversal, cancellation undo.
- Complexity/model — M; GPT-6.2 Sol High for irreversible state transitions.

### IMP-014 — Simulated initiation, pending recovery and timeout

- Objective/dependencies — Persist exactly one eligible pending attempt and work, using trusted server configuration; IMP-011, IMP-013.
- Requirements — FR-021, FR-022, FR-024, FR-025, FR-027, FR-060, NFR-006, NFR-009, NFR-012.
- Modules/tables/API — Payment links, Obligations and payments, Payment simulation; payment_link, payment_obligation, payment_attempt, simulation_work; initiateGuestAttempt, getGuestPaymentRequest integration, listAttempts and targeted obligation/attempt reads.
- Scope/deliverables — Obligation → exact link → pending attempt lock and fresh eligibility/time; persist attempt plus one work instruction with stable result UUID/outcome and original five-minute deadline. Resolve expired attempts synchronously on access and bounded timeout sweep with database wall clock; pending reuse and expected latest attempt number for deliberate retry. React pending, retry and reopening flows with explicit simulation status; keep initiation user exposure gated until durable worker completes.
- Tests/acceptance — DB-008, DB-021, DB-023–025, DB-039; API-014–017, API-026, API-035; one attempt/work under concurrent initiation, no deadline reset, deadline equality timeout, no initiation after revoke/paid/cancel, stale retries do not create attempts. Browser closure preserves original deadline; restart shows timeout. Result-side races finish IMP-015.
- Exclusions — Public outcome/scenario API, client-authoritative amount or success.
- Complexity/model — L; GPT-6.2 Sol High for deadline and replay ordering.

### IMP-015 — Durable simulated results and worker recovery

- Objective/dependencies — Complete asynchronous payment end-to-end with exactly-once business effect; IMP-014.
- Requirements — FR-021, FR-022, FR-025, FR-026, FR-027, FR-028, FR-033, FR-038, FR-043, FR-044, FR-059, FR-060, NFR-006, NFR-007, NFR-009, NFR-012.
- Modules/tables/API — Payment simulation, Obligations and payments, Reconciliation and reporting; simulation_work, payment_attempt, payment_obligation, payment_record, result_delivery; listDeliveries, listAttempts and guest/status/payment-history integration; internal delivery only.
- Scope/deliverables — Short SKIP LOCKED claim transaction, stable persisted outcome/identity, recoverable token/lease, bounded backoff/exhaustion, acknowledgment guarded by current claim after business commit. Financial result lock obligation then attempt, fresh post-lock clock and eligibility, ARCH-002 classification precedence and dispositions, atomic outcome/payment/occurrence, preserve terminal facts. Unique simulated reference independent of timestamp. Isolated demo fixtures produce success and failure then explicit successful retry through normal UI; no restarts/DB edits between demo scenarios. Complete payer polling and history feedback.
- Tests/acceptance — DB-009–014, DB-021–025, DB-028–031, DB-037, DB-039, DB-042, DB-045; API-015–018, API-024–026, API-032; parameterized result classification, lock barriers for timeout/payment/cancel/revoke races in both orders, fault injection before/after business commit and acknowledgment, stale worker and exhaustion, restart/reopen and late/conflicting result histories. Exactly one active payment, no partial transitions, correct totals and independent browser closure. Use approved operational defaults and validate configuration.
- Exclusions — External broker/provider, real funds, public scenario control.
- Complexity/model — L; GPT-6.2 Sol High for durable processing and concurrency. Review result transaction and queue mechanics in separate focused interactions.

### IMP-016 — Reminder preparation and copy authorization

- Objective/dependencies — Enable reviewed individual reminders using current eligible links; IMP-015.
- Requirements — FR-050, FR-051, FR-052, FR-053, NFR-003, NFR-009.
- Modules/tables/API — Reminders reads Collections, Obligations and payments and Payment links; collection_cycle, payment_obligation, payment_record, payment_link; prepareReminder, authorizeReminderCopy.
- Scope/deliverables — Produce purpose, full amount, due date, current valid individual link; recheck exact reviewed link and eligibility under approved locks at final copy authorization. Browser review/copy, selectable text fallback for clipboard denial, honest feedback and explicit re-prepare after replacement.
- Tests/acceptance — DB-027, API-028; payment, cancellation and revoke/replace between preparation and final check block copying; browser clipboard grant/denial, keyboard labels and no false delivery claim.
- Exclusions — Bulk reminders, WhatsApp shortcut, sharing history, automated delivery.
- Complexity/model — M; GPT-6.2 Sol Medium for exact-link race and browser behavior.

### IMP-017 — Complete MVP acceptance and focused hardening

- Objective/dependencies — Validate the integrated MVP and resolve defects; IMP-016.
- Requirements — All 59 P0, especially NFR-001–012.
- Modules/tables/API — All eight modules, twelve tables, all 38 operations.
- Scope/deliverables — Run full incremental regression suite, requirement-by-requirement validation, all nine UJ journeys, all DB-001–046 and API-001–037 scenarios, OpenAPI contract consistency, cross-tenant/nested-ID security, browser security and credential/log inspection, restart/fault/concurrency, accessibility and measured workload. Review code and dependencies with Codex and debug failing cases in focused fixes. Record reproducible commands, environment, results and unresolved defects; API-038 remains a recovery design consideration.
- Tests/acceptance — All P0 criteria pass; representative desktop/mobile, keyboard navigation, labels and non-color status cues; at least 95% common interactive operations within two seconds on 100 participants, 12 cycles and five simultaneous users, with async latency measured separately. No open P0 defect, actual evidence and human sign-off.
- Exclusions — Product adoption claims and P1/P2 additions.
- Complexity/model — L; GPT-6.2 Sol High for cross-slice failure diagnosis; Medium for routine test execution.

### IMP-018 — Deployable versioned release and operational automation

- Objective/dependencies — Package, verify and prepare an explicitly approved release; IMP-017.
- Requirements — NFR-001, NFR-004, NFR-006, NFR-008, NFR-012.
- Modules/tables/API — All modules/tables; same-origin public contract; restricted Actuator management.
- Scope/deliverables — Docker image with built React assets, Compose for one host/PG persistent volume or approved managed PG, HTTPS reverse proxy, private DB/network, runtime/migration separation, externally provisioned secrets and production profiles. GitHub Actions quality gates and versioned image with explicit deployment step. Operational docs for startup, migration verification, key rotation, restart/rollback, safe recovery boundaries, queue/HTTP/DB metrics and alerts, restricted health/readiness and read-only integrity diagnostics. Production headers, redaction and proxy admission errors validated.
- Tests/acceptance — Clean deploy and migration on representative environment; CI full suite, image smoke, HTTPS/session flags, CSP, API-030–034 and API-037 relevant deployed checks; persisted history and pending deadlines across app restart, worker recovery, no public management or scenario controls. Release candidate has reproducible runbook, actual results and explicit owner approval before publishing/deploying.
- Exclusions — Automated backup recovery (P1), HA, extra infrastructure or production real-money service.
- Complexity/model — M; GPT-6.2 Sol Medium for delivery integration; High only if security/migration failures warrant it.

## 4. Milestones and cumulative gates

Every task runs applicable compilation/type-check, unit tests, real PostgreSQL migration/integration tests, contract/security checks and slice browser tests. A gate is passed only when its named scenarios have recorded actual results. If tooling is missing, establish it in the relevant foundation/slice task; do not mark verification complete on a static inspection alone.

| Gate | Tasks through | Runnable demonstration and mandatory checks |
|---|---|---|
| G1 Foundation | IMP-003 | Fresh local startup, reproducible backend and frontend builds, smoke browser, local CI-equivalent checks and separately recorded hosted CI results when available, clean/repeated Liquibase apply and constraints, module boundaries and OpenAPI validation. |
| G2 Authenticated collector | IMP-006 | Register/sign in/out, create/edit participants, manage roster; unit, integration, session/CSRF, ownership, nested-ID and browser tests. |
| G3 End-to-end collection | IMP-010 | Change roster, create and edit draft, review, activate, inspect issued debts and dashboard; stale/replay, rollback, concurrent issuance, immutable terms, initial links, exact money and IST reporting. |
| G4 Guest access and manual reconciliation | IMP-013 | Share private link, view request as guest, revoke/replace, manual cash and UPI, correction/cancellation and refreshed totals; capability, cryptography, reference/request replay, concurrency and audit tests. |
| G5 Guest payment, failure, retry and concurrency | IMP-015 | Successful simulated payment, failure/retry, pending reopen, timeout and process restart; duplicate/late/conflicting result, payment/cancel/reversal/revoke races, durable claim/ack faults, no untrusted outcome, reports reconcile. |
| G6 Complete MVP | IMP-017 | Individual reminder final check and copy plus all nine journeys, all P0 acceptance criteria, 46 DB scenarios and API-001–037, contract/security review, accessibility and measured performance. |
| G7 Deployable release | IMP-018 | Versioned image, clean representative HTTPS deployment, migration and restart validation, CI regression, operational access, safe logging, persistence and release approval. |

## 5. Requirements traceability

All rows have **planned** coverage only. Implementation and verification are **not started** for every row. Task IDs below refer to §3; gates are the initial feature or final cross-cutting planned validation points. G6 rechecks every P0 acceptance criterion in REQ-001 §14, with G7 deployed regression where applicable. The approved DB and API matrices remain detailed test specifications, and the task records identify relevant cases. Record implemented and verified status separately during delivery with links to commits and actual test evidence after human approval.

| P0 requirements | Planned implementation tasks | Planned validation gate |
|---|---|---|
| FR-001, FR-002, FR-003 | IMP-004 | G2 |
| FR-005 | IMP-005 | G2 |
| FR-006 | IMP-006 | G2 |
| FR-007, FR-008 | IMP-006, IMP-007, IMP-009 | G3 |
| FR-011, FR-012, FR-015, FR-057 | IMP-007, IMP-009 | G3 |
| FR-013, FR-014 | IMP-009 | G3 |
| FR-018, FR-019, FR-020, FR-022 | IMP-008, IMP-009, IMP-011, IMP-014, IMP-015 | G4, G5 |
| FR-021 | IMP-011, IMP-012, IMP-013, IMP-014, IMP-015 | G5 |
| FR-024, FR-025, FR-027 | IMP-014, IMP-015 | G5 |
| FR-026, FR-028, FR-059, FR-060 | IMP-014, IMP-015 | G5 |
| FR-029, FR-030, FR-031, FR-032 | IMP-012 | G4 |
| FR-033 | IMP-012, IMP-015 | G5 |
| FR-035, FR-036, FR-037, FR-039, FR-040 | IMP-010 | G3, G6 |
| FR-038 | IMP-010, IMP-012, IMP-013, IMP-014, IMP-015 | G5 |
| FR-043 | IMP-015 | G5 |
| FR-044 | IMP-012, IMP-013, IMP-015 | G4, G5 |
| FR-045 | IMP-012, IMP-013 | G4 |
| FR-046, FR-047, FR-048, FR-058 | IMP-013 | G4, G5 |
| FR-050, FR-051, FR-052, FR-053 | IMP-016 | G6 |
| NFR-001, NFR-002 | IMP-002, IMP-004–011, IMP-017, IMP-018 | G2, G4, G6, G7 |
| NFR-003, NFR-004, NFR-005 | IMP-004, IMP-008, IMP-011, IMP-016, IMP-017, IMP-018 | G4, G6, G7 |
| NFR-006, NFR-007 | IMP-002, IMP-009–015, IMP-017 | G3–G6 |
| NFR-008 | IMP-017, IMP-018 | G6, G7 |
| NFR-009, NFR-010, NFR-011 | IMP-003, IMP-004–016, IMP-017 | G2–G6 |
| NFR-012 | IMP-002, IMP-004, IMP-009, IMP-013–015, IMP-017, IMP-018 | G5–G7 |

Deferred P1 (10): FR-004 account recovery, FR-009 bulk import, FR-010 search/filter participants, FR-016 participant-specific amounts, FR-041 consolidated cross-cycle payment history, FR-042 export, FR-054 multi-participant reminders, FR-055 reminder history, FR-061 WhatsApp sharing, NFR-013 backup recovery. Approved pagination and obligation status filtering remain P0; operational restart persistence is P0.

Deferred P2 (5): FR-017 automatic cycles, FR-023 configurable link expiry, FR-034 attachments, FR-049 advanced reconciliation, FR-056 automated reminders. REQ-001 §3 non-goals also remain excluded. Document stale-backup revocation safety per ARCH-003 before release, with actual recovery implementation deferred under NFR-013.

## 6. Risks, dependencies and mitigations

| Risk/bottleneck | Mitigation and owner checkpoint |
|---|---|
| Toolchain incompatibility, no existing build | Pin compatible supported versions and prove local/CI parity at G1 before coding slices; record decisions. |
| Incorrect downstream schema assumptions | Base migrations on ARCH-002, inspect constraints with PostgreSQL and keep ownership code in its module. Review first migration and any backward-compatible change before execution against durable data. |
| Activation/link dependency creates partial issuance | Build credential interface first, use common transaction and rollback fault tests at G3. |
| Replay, uniqueness, cancellation and timeout races | Use sole financial writer, obligation-first locks, exact fresh state/clock, database constraints and fresh bounded retries; test both orders using independent connections. |
| Result worker crash/exhaustion | Persist work with attempt, separate claim and financial transactions, recover leases and acknowledge conditionally after business commit; monitor fixed deadlines and diagnostics. |
| Security leakage or cross-tenant access | Validate scope at every boundary, test mismatched owned parents, isolate guest credentials/cookies, review logs and key rotation early and in production configuration. |
| Precision or report drift | Keep IDs/money strings, exact aggregation from authoritative facts and one IST date; verify cancellation/reversal/N/A and concurrent reads. |
| Browser/server contract mismatch | Validate OpenAPI from foundation, build typed adapters and tests per operation; integrate screens as slices land. |
| Scope creep and late acceptance failures | Preserve deferrals, exercise nine journeys incrementally, review traceability at each gate. Fix failing P0 before moving to deployment. |
| Single-host outage, stale restore, sensitive copies | Persist DB volume across restarts, provision separate secrets, document approved safe restore boundary and key lifecycle; defer backup recovery/HA, avoid exposing possibly resurrected credentials. |
| Workload performance | Measure approved workload and query plans, use bounded pagination/claims, avoid N+1 and speculative caching; fix observed failures. |
| Demo realism | Use fictional fixtures and labeled simulated outcomes; collector verifies external receipts independently, adoption hypotheses remain open. |

## 7. Task definition of done

- [ ] Review task prerequisites and relevant approved requirements, architecture decisions, contract operations and validation scenarios.
- [ ] Implement the scoped slice within approved module boundaries, with no unrelated changes; verify exact money/ID/date representation, locking and authorization where applicable.
- [ ] Execute relevant compile/build/type-check, unit, PostgreSQL migration/integration, API/contract, security/concurrency and browser checks. Run cumulative regressions appropriate to the gate.
- [ ] Compare schema and HTTP compatibility with approved designs; verify migration upgrade/reapply and rollback safety as applicable.
- [ ] Review diff, test coverage, privacy/security and credentials; no sensitive information in source, logs, fixtures or evidence.
- [ ] Record actual commands, environment, outcomes, requirement coverage, known limitations/failures and any confirmed model settings in task evidence. Distinguish planned, implemented and verified; do not invent results.
- [ ] Obtain human review before staging or committing. Keep commits focused and get release/deployment approval where applicable.

## 8. Product owner approval and execution clarifications

The product owner approved version 1.0, all 18 implementation tasks, seven milestone gates, requirements traceability, model and reasoning-effort recommendations and AGENTS.md on 22 December 2026. Retain the approved MVP scope and sequence.

- Keep implementation documentation and evidence concise, recording material decisions and actual verification results.
- Integrate frontend functionality and automated tests within applicable implementation slices.
- Establish reproducible local containers and builds early in IMP-001/G1. Identify deployment compatibility blockers during foundation and subsequent slices, before final release preparation.
- Record locally executed CI-equivalent checks separately from actual GitHub Actions runs and their results. A local pass does not establish a hosted CI pass.
- Defer deployment environment confirmation and explicit release authorization to IMP-018.

 Confirm engineering foundation version pins, build/repository layout and verification commands after IMP-001 validates them. Confirm release host/database choice (single-host Compose or managed PostgreSQL within the approved deployment), HTTPS/secrets provisioning and explicit release authorization during IMP-018, before deployment. These are engineering selections within existing architecture. Any concrete contradiction between approved sources or blocker requiring a change to an approved decision must be presented for human resolution before affected implementation proceeds.

[Repository instructions](../../AGENTS.md) · [PLAN-001 evidence](../../evidence/plan/PLAN-001.md)

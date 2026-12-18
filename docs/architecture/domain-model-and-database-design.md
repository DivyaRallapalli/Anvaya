# ARCH-002 — Domain Model and Database Design

**Project** — Anvaya  
**Version** — 1.0  
**Status** — Approved  
**Date** — 19 December 2026  
**Sources** — [DISC-001](../discovery/problem-understanding.md), [REQ-001 v1.0](../requirements/product-requirements.md), [ARCH-001 v1.0](high-level-architecture.md)

The product owner approved the eight modules, twelve-table model, transactional strategy, DD-001 through DD-010 and the finalization refinements. REQ-001 governs product behavior. ARCH-001 governs the modular monolith, PostgreSQL persistence, session authentication and recoverable simulation. SQL in this document is illustrative design material. Validation scenarios are planned.

## 1. Domain model and ownership

| Module | Aggregate roots and owned records | Responsibilities |
|---|---|---|
| Identity and access | Collector | Unique identity, credentials and authenticated context |
| Participants and groups | Participant, ParticipantGroup, GroupMembership | Editable profiles and reusable roster membership |
| Collections | CollectionCycle, CycleSelection | Draft editing, reviewed preview, activation and frozen terms |
| Obligations and payments | PaymentObligation, PaymentAttempt, PaymentRecord, ResultDelivery | Eligibility, fulfillment, cancellation, reversal, deadline resolution and result disposition |
| Payment links | PaymentLink | Individual capability issuance, validation, revocation and replacement |
| Payment simulation | SimulationWork | Stable result and outcome, scheduling, claims, retry and recovery |
| Reconciliation and reporting | Read-only queries | Status, history and totals from authoritative records |
| Reminders | Stateless preparation and copy validation | Individual reminder content and final eligibility |

An obligation is the financial aggregate root and serialization resource. Attempts and accepted records have independent identities and lifecycles within its consistency boundary. Load only records needed by an operation. A pending attempt neither fulfills nor reserves an obligation. Simulation owns technical work and delivers outcomes through the financial module's interface. A guest payer may be someone other than the participant and needs no account or separate entity.

Application use cases coordinate activation across Collections, Participants and groups, Obligations and payments and Payment links. Initiation coordinates Payment links, Obligations and payments and Payment simulation. These use cases share one local transaction. Only the owning module writes its records. Reconciliation uses controlled cross-module reads. Reminders ask the financial and link modules for current eligibility. Timeout and result processing use the same financial domain operations. No P0 reminder or balance table is necessary.

Value objects include INR Money (integer paise), DueDate and ManualPaymentDate (IST calendar dates), AttemptDeadline (elapsed five minutes), ExternalUpiReference (canonical opaque text), nonblank CancellationReason and ReversalReason, and confidential PaymentLinkCredential. Use small validated domain types as appropriate.

```mermaid
classDiagram
    Collector "1" --> "0..*" Participant : owns
    Collector "1" --> "0..*" ParticipantGroup : owns
    Collector "1" --> "0..*" CollectionCycle : owns
    ParticipantGroup "1" *-- "0..*" GroupMembership
    Participant "1" --> "0..*" GroupMembership
    ParticipantGroup "1" --> "0..*" CollectionCycle : source
    CollectionCycle "1" *-- "0..*" CycleSelection
    Participant "1" --> "0..*" CycleSelection
    CycleSelection "1" --> "0..1" PaymentObligation : issues
    PaymentObligation "1" *-- "0..*" PaymentAttempt
    PaymentObligation "1" *-- "0..*" PaymentRecord
    PaymentObligation "1" --> "1..*" PaymentLink
    PaymentLink "1" --> "0..*" PaymentAttempt : initiates
    PaymentLink "0..1" --> "0..1" PaymentLink : successor
    PaymentAttempt "0..1" --> "0..1" PaymentRecord : accepted as
    PaymentAttempt "1" --> "1" SimulationWork
    PaymentAttempt "1" *-- "0..*" ResultDelivery

    class CollectionCycle {
        title
        amountPaise
        dueDate
        activatedAt
        activate()
    }
    class PaymentObligation {
        participantNameAtIssue
        cancelledAt
        cancel()
        deriveStatus()
    }
    class PaymentAttempt {
        initiatedAt
        deadlineAt
        status
        resolve()
    }
    class PaymentRecord {
        amountPaise
        channel
        manualRequestId
        reversedAt
        reverse()
    }
    class PaymentLink {
        revokedAt
        revoke()
        replace()
    }
    class SimulationWork {
        resultId
        plannedOutcome
        claimToken
        state
    }
    class ResultDelivery {
        resultId
        receivedOutcome
        classification
        disposition
    }
```

Each draft selection has zero obligations. Every activated selection has exactly one. Each issued obligation initially has one valid link and may retain revoked predecessors. At most one payment is active and at most one attempt is unresolved. Manual payments have no attempt.

## 2. Representation and authoritative state

Ordinary entities use BIGINT GENERATED ALWAYS AS IDENTITY. Numeric keys are compact (8 bytes versus 16 for UUID), simple to join and appropriate for one database. UUIDs are useful for independently generated result IDs, simulated references, manual request IDs and claim tokens. Neither kind of entity identifier grants access. Guest credentials are independent secure random tokens.

Use BIGINT paise for individual monetary amounts, positive and within signed 64-bit range. Reject fractional paise and out-of-range inputs. Java calculations must use checked arithmetic or arbitrary precision (for example BigInteger); PostgreSQL SUM(bigint) returns numeric, and previews should cast to numeric before multiplying. Calculate percentages using exact decimal arithmetic and round only for display. Future API design must preserve 64-bit identifiers and monetary precision end to end, including values above JavaScript's safe integer limit. Decimal strings are a suitable candidate for that task.

Use DATE for due and manual payment dates interpreted as IST calendar dates, and TIMESTAMPTZ for absolute business, audit, scheduling and lease instants. Capture one current IST date per report using (clock_timestamp() AT TIME ZONE 'Asia/Kolkata')::date. Due dates may be in the past. Overdue begins the day after the due date.

| Entity | Persisted facts | Derived presentation |
|---|---|---|
| Cycle | activated_at | Draft or Activated, completion |
| Obligation | issuance and cancellation, active payment existence | Outstanding, Overdue, Paid, Cancelled |
| Attempt | status, initiation, deadline, resolution and reason | Latest applicable outcome |
| Payment | original acceptance and reversal facts | Active or Reversed |
| Link | issuance, revocation, predecessor | Valid or Revoked |
| Work | processing state, availability and claim | Eligible to claim or recover |
| Report | authoritative obligations and payments | Monetary totals and completion |

No independent paid flag, overdue flag, balance counter or stored completion percentage. An activated cycle remains activated even when all obligations are paid or cancelled.

## 3. Relational schema

### 3.1 Conventions

The following compact data dictionary specifies every column. ID means BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY. T means TIMESTAMPTZ. A question mark denotes nullable with default NULL. All other fields are NOT NULL with no default unless shown. Created and updated timestamps default to clock_timestamp(), with updated_at maintained on mutation. Decision timestamps are supplied explicitly after required locks. All status/reason codes use TEXT checked against the indicated sets.

All owner-bearing tables are scoped by collector_id. Each foreign key to an owned entity includes collector_id and any additional parent scope indicated below. Declare corresponding nonpartial UNIQUE parent keys. Use restrictive deletion for historical records and no cascading financial deletes. Index referencing keys where existing indexes do not cover the required prefix. Referenced IDs and owner IDs are immutable. Mandatory text must be nonblank. Historical state changes are restricted to the prescribed transitions.

### 3.2 collector — Identity and access

```text
id                   ID
email                TEXT COLLATE "C"
display_name         TEXT
password_hash        TEXT
created_at           T DEFAULT clock_timestamp()
updated_at           T DEFAULT clock_timestamp()
```

PK id. UNIQUE email in canonical form. Normalize registration and login consistently using locale-independent case folding/lowercase under a defined supported email syntax, trim surrounding whitespace and validate email. The security design will fix the exact supported international email syntax and canonicalization implementation. Store one canonical identity and enforce uniqueness using deterministic comparison. Nonblank email, display name and hash. Retain account identity while historical rows reference it. No custom session table is needed for the initial deployment.

### 3.3 participant — Participants and groups

```text
id                   ID
collector_id         BIGINT
name                 TEXT
contact_phone        TEXT?
contact_email        TEXT?
created_at           T DEFAULT clock_timestamp()
updated_at           T DEFAULT clock_timestamp()
```

FK collector_id to collector.id, UNIQUE (collector_id,id). Required name and optional nonblank contacts. No name/contact uniqueness. Composite key supports owner listing. Profiles are editable. No hard-delete P0 workflow.

### 3.4 participant_group — Participants and groups

```text
id                   ID
collector_id         BIGINT
name                 TEXT
created_at           T DEFAULT clock_timestamp()
updated_at           T DEFAULT clock_timestamp()
```

FK collector_id to collector.id, UNIQUE (collector_id,id). Nonblank name. Group names need not be unique. Editable roster identity persists while referenced by cycles.

### 3.5 group_membership — Participants and groups

```text
collector_id         BIGINT
group_id             BIGINT
participant_id       BIGINT
joined_at            T DEFAULT clock_timestamp()
```

PK (collector_id,group_id,participant_id). Composite FKs to participant_group and participant. Reverse index (collector_id,participant_id,group_id). Membership is inserted or removed under the group lock. Historical obligations do not reference this mutable association.

### 3.6 collection_cycle — Collections

```text
id                   ID
collector_id         BIGINT
group_id             BIGINT
title                TEXT
amount_paise         BIGINT
due_date             DATE
draft_version        BIGINT DEFAULT 0
activated_at         T?
created_at           T DEFAULT clock_timestamp()
updated_at           T DEFAULT clock_timestamp()
```

UNIQUE (collector_id,id), scoped group FK, positive amount, nonnegative version, nonblank title. Index (collector_id,created_at DESC,id DESC) and (collector_id,due_date,id) WHERE activated_at IS NOT NULL. Draft edits increment version. Activated cycle terms and associations are frozen. A database trigger guards activated terms and activation identity against subsequent modification or deletion (Section 5). Repeat cycles use the current roster and independent terms.

### 3.7 cycle_selection — Collections

```text
collector_id         BIGINT
cycle_id             BIGINT
participant_id       BIGINT
selected_at          T DEFAULT clock_timestamp()
```

PK (collector_id,cycle_id,participant_id). Scoped cycle and participant FKs. Reverse index (collector_id,participant_id,cycle_id). Draft selection can change under the cycle lock. Freeze and retain the exact selected roster on activation. It references the participant directly and survives membership removal.

### 3.8 payment_obligation — Obligations and payments

```text
id                        ID
collector_id              BIGINT
cycle_id                  BIGINT
participant_id            BIGINT
participant_name_at_issue TEXT
issued_at                 T
cancelled_at              T?
cancelled_by              BIGINT?
cancellation_reason       TEXT?
```

UNIQUE (collector_id,id) and (collector_id,cycle_id,participant_id). Composite FK to cycle_selection on the latter triple. FK cancelled_by to collector.id. Nonblank immutable issued name. Cancellation fields absent together or complete, actor equals collector_id, time >= issued_at and mandatory nonblank reason. Index (collector_id,participant_id,cycle_id); optional active subset index (collector_id,cycle_id,id) WHERE cancelled_at IS NULL. Amount and due date inherit immutable cycle terms. Retain issued identity, name, associations and cancellation history. Profile edits do not change the issued name. Never snapshot participant contacts.

### 3.9 payment_link — Payment links

```text
id                   ID
collector_id         BIGINT
obligation_id        BIGINT
token_digest         BYTEA
token_ciphertext     BYTEA?
encryption_key_id    TEXT?
previous_link_id     BIGINT?
issued_at            T
revoked_at           T?
revoked_by           BIGINT?
```

Scoped obligation FK; UNIQUE (collector_id,obligation_id,id), UNIQUE token_digest, unique non-null previous_link_id, scoped self-FK (collector_id,obligation_id,previous_link_id) to the same triple. Prevent self-reference. Only one root and one unrevoked link per obligation. Index (collector_id,obligation_id,issued_at DESC,id DESC). Active requires nonempty protected ciphertext envelope and key identifier with no revocation information. Revoked requires actor and timestamp and NULL ciphertext and key ID. Actor FK to collector, actor equals owner, revoked_at >= issued_at. Digest remains globally unique even after revocation. Retain lineage permanently within business history. Never restore a revoked credential.

### 3.10 payment_attempt — Obligations and payments

```text
id                   ID
collector_id         BIGINT
obligation_id        BIGINT
initiating_link_id   BIGINT
attempt_number       INTEGER
status               TEXT DEFAULT 'PENDING'
initiated_at         T
deadline_at          T
resolved_at          T?
failure_reason       TEXT?
```

Scoped obligation FK and composite initiating-link FK (collector_id,obligation_id,initiating_link_id) to payment_link. UNIQUE (collector_id,id), (collector_id,obligation_id,id), (collector_id,obligation_id,attempt_number); positive attempt number allocated under obligation lock. One pending attempt per obligation. Deadline exactly initiation plus five minutes. Status PENDING, SUCCEEDED or FAILED. Pending has no resolution data. Success resolves strictly before deadline without failure reason. Failed requires time and reason (SIMULATED_FAILURE, TIMEOUT, ALREADY_PAID, OBLIGATION_CANCELLED). Timeout at or after deadline, other terminal resolutions before deadline. Index (deadline_at,id) WHERE status='PENDING'. Preserve terminal attempts and original times indefinitely within mandatory history.

### 3.11 payment_record — Obligations and payments

```text
id                     ID
collector_id           BIGINT
obligation_id          BIGINT
channel                TEXT
amount_paise           BIGINT
attempt_id             BIGINT?
simulated_reference    UUID?
manual_request_id      UUID?
external_upi_reference TEXT COLLATE "C"?
payment_date           DATE?
recorded_by            BIGINT?
recorded_at            T
reversed_at            T?
reversed_by            BIGINT?
reversal_reason        TEXT?
```

Scoped obligation FK; optional composite FK (collector_id,obligation_id,attempt_id) to payment_attempt. UNIQUE attempt_id and simulated_reference when supplied. Collector-scoped unconditional uniqueness over non-null manual_request_id (including reversed payments). Positive amount. Partial unique indexes for one active payment and one active nonblank UPI reference per collector. Recording and reversal actor FKs to collector.id, equal collector_id when present.

| Field | SIMULATED | MANUAL_CASH | MANUAL_UPI |
|---|---|---|---|
| attempt_id | Required | NULL | NULL |
| simulated_reference | Required | NULL | NULL |
| manual_request_id | NULL | Required | Required |
| external_upi_reference | NULL | NULL | Optional |
| payment_date | NULL | Required | Required |
| recorded_by | NULL | Required | Required |
| Reversal | Prohibited | Permitted | Permitted |

Use channel-shape checks and complete-or-absent reversal fields with nonblank reason and reversed_at >= recorded_at. Compare accepted amount with immutable issued amount under lock. Simulated recorded_at represents acceptance date/time. Manual record preserves entered date and separate recording time. Index (collector_id,obligation_id,recorded_at DESC,id DESC). Original record and request identity immutable after creation, reversal only appends correction fields.

### 3.12 result_delivery — Obligations and payments

```text
id                   ID
collector_id         BIGINT
attempt_id           BIGINT
result_id            UUID
received_outcome     TEXT
classification       TEXT
disposition          TEXT
reason_code          TEXT?
received_at          T
processed_at         T
```

Scoped attempt FK (collector_id,attempt_id). Outcome SUCCESS or FAILURE. Classification FIRST, DUPLICATE, CONFLICTING or LATE. Disposition ACCEPTED_SUCCESS, ACCEPTED_FAILURE, REJECTED_PAID, REJECTED_CANCELLED, TIMED_OUT or PRESERVED_TERMINAL. FIRST allows accepted/rejected dispositions, DUPLICATE allows PRESERVED_TERMINAL, LATE allows PRESERVED_TERMINAL or TIMED_OUT, and CONFLICTING allows accepted/rejected dispositions, PRESERVED_TERMINAL or TIMED_OUT according to the current attempt state. Classification never changes the business eligibility rules. Reason required for rejection and timeout, optional diagnostic for preserved terminal. Enforce supported combinations. processed_at >= received_at under consistent database clock. Index (collector_id,attempt_id,processed_at,id), (collector_id,attempt_id,result_id,received_outcome) and (result_id,id). Result IDs deliberately repeat. Append-only committed delivery audit. No FK to work result identity because conflicting injected results must be traceable.

### 3.13 simulation_work — Payment simulation

```text
id                   ID
collector_id         BIGINT
attempt_id           BIGINT
result_id            UUID
planned_outcome      TEXT
state                TEXT DEFAULT 'READY'
available_at         T
claim_token          UUID?
lease_until          T?
claim_count          INTEGER DEFAULT 0
last_error_code      TEXT?
last_error_at        T?
completed_at         T?
exhausted_at         T?
created_at           T DEFAULT clock_timestamp()
updated_at           T DEFAULT clock_timestamp()
```

Scoped attempt FK. UNIQUE attempt_id and result_id. Outcome SUCCESS or FAILURE. State READY, CLAIMED, COMPLETED or EXHAUSTED. Nonnegative claim count. Claim token and lease present exactly while CLAIMED. Completion or exhaustion timestamp present exactly in respective terminal state. Error code and timestamp present together. Index (available_at,id) WHERE state='READY' and (lease_until,id) WHERE state='CLAIMED'. Stable planned result and attempt association never change. Retain completed and exhausted rows for diagnosis in MVP. Later technical retention may remove completed work with preserved mandatory business audit, subject to review.

## 4. ER diagram

```mermaid
erDiagram
    COLLECTOR ||--o{ PARTICIPANT : owns
    COLLECTOR ||--o{ PARTICIPANT_GROUP : owns
    COLLECTOR ||--o{ COLLECTION_CYCLE : owns
    PARTICIPANT_GROUP ||--o{ GROUP_MEMBERSHIP : contains
    PARTICIPANT ||--o{ GROUP_MEMBERSHIP : joins
    PARTICIPANT_GROUP ||--o{ COLLECTION_CYCLE : supplies
    COLLECTION_CYCLE ||--o{ CYCLE_SELECTION : selects
    PARTICIPANT ||--o{ CYCLE_SELECTION : selected
    CYCLE_SELECTION ||--o| PAYMENT_OBLIGATION : issues
    PAYMENT_OBLIGATION ||--|{ PAYMENT_LINK : authorizes
    PAYMENT_LINK o|--o| PAYMENT_LINK : predecessor
    PAYMENT_OBLIGATION ||--o{ PAYMENT_ATTEMPT : receives
    PAYMENT_LINK ||--o{ PAYMENT_ATTEMPT : initiates
    PAYMENT_OBLIGATION ||--o{ PAYMENT_RECORD : fulfilled_by
    PAYMENT_ATTEMPT o|--o| PAYMENT_RECORD : produces
    PAYMENT_ATTEMPT ||--o{ RESULT_DELIVERY : receives
    PAYMENT_ATTEMPT ||--|| SIMULATION_WORK : schedules
    COLLECTOR {
        bigint id PK
        text email UK
    }
    PARTICIPANT {
        bigint id PK
        bigint collector_id FK
        text name
    }
    PARTICIPANT_GROUP {
        bigint id PK
        bigint collector_id FK
    }
    GROUP_MEMBERSHIP {
        bigint collector_id PK,FK
        bigint group_id PK,FK
        bigint participant_id PK,FK
    }
    COLLECTION_CYCLE {
        bigint id PK
        bigint collector_id FK
        bigint group_id FK
        bigint amount_paise
        date due_date
        timestamptz activated_at
    }
    CYCLE_SELECTION {
        bigint collector_id PK,FK
        bigint cycle_id PK,FK
        bigint participant_id PK,FK
    }
    PAYMENT_OBLIGATION {
        bigint id PK
        bigint collector_id FK
        bigint cycle_id FK
        bigint participant_id FK
        text participant_name_at_issue
        timestamptz cancelled_at
    }
    PAYMENT_LINK {
        bigint id PK
        bigint collector_id FK
        bigint obligation_id FK
        bigint previous_link_id FK
        bytea token_digest UK
        bytea token_ciphertext
        text encryption_key_id
        timestamptz revoked_at
    }
    PAYMENT_ATTEMPT {
        bigint id PK
        bigint collector_id FK
        bigint obligation_id FK
        bigint initiating_link_id FK
        text status
        timestamptz deadline_at
    }
    PAYMENT_RECORD {
        bigint id PK
        bigint collector_id FK
        bigint obligation_id FK
        bigint attempt_id FK,UK
        uuid manual_request_id
        uuid simulated_reference UK
        bigint amount_paise
        text channel
        timestamptz reversed_at
    }
    RESULT_DELIVERY {
        bigint id PK
        bigint collector_id FK
        bigint attempt_id FK
        uuid result_id
        text received_outcome
        text classification
        text disposition
    }
    SIMULATION_WORK {
        bigint id PK
        bigint collector_id FK
        bigint attempt_id FK,UK
        uuid result_id UK
        text state
        uuid claim_token
    }
```

Relationships show essential identifying associations. All composite owner keys and actor FKs are specified in Section 3. The manual request identity is unique within a collector, not globally. An issued name remains stable after participant profile edits or group membership removal. Earlier obligations stay in their original cycle and remain independently payable unless cancelled or paid.

## 5. Integrity constraints and indexes

PostgreSQL enforces structural shape, foreign keys and uniqueness. Transactional domain operations enforce eligibility, completeness and transitions spanning records. Reference PostgreSQL documentation for [constraints](https://www.postgresql.org/docs/current/ddl-constraints.html) and [partial indexes](https://www.postgresql.org/docs/current/indexes-partial.html).

```sql
-- Illustrative fragments, assuming tables and referenced unique keys exist.
ALTER TABLE group_membership
    ADD FOREIGN KEY (collector_id, participant_id)
    REFERENCES participant (collector_id, id);

ALTER TABLE payment_obligation
    ADD CONSTRAINT uq_obligation_selection
        UNIQUE (collector_id, cycle_id, participant_id),
    ADD FOREIGN KEY (collector_id, cycle_id, participant_id)
        REFERENCES cycle_selection (collector_id, cycle_id, participant_id);

ALTER TABLE payment_record
    ADD FOREIGN KEY (collector_id, obligation_id, attempt_id)
        REFERENCES payment_attempt (collector_id, obligation_id, id);

CREATE UNIQUE INDEX uq_active_payment
    ON payment_record (collector_id, obligation_id)
    WHERE reversed_at IS NULL;

CREATE UNIQUE INDEX uq_pending_attempt
    ON payment_attempt (collector_id, obligation_id)
    WHERE status = 'PENDING';

CREATE UNIQUE INDEX uq_active_upi_reference
    ON payment_record (collector_id, external_upi_reference COLLATE "C")
    WHERE channel = 'MANUAL_UPI'
      AND reversed_at IS NULL
      AND external_upi_reference IS NOT NULL;

CREATE UNIQUE INDEX uq_manual_request
    ON payment_record (collector_id, manual_request_id)
    WHERE manual_request_id IS NOT NULL;

CREATE UNIQUE INDEX uq_current_link
    ON payment_link (collector_id, obligation_id)
    WHERE revoked_at IS NULL;

CREATE UNIQUE INDEX uq_initial_link
    ON payment_link (collector_id, obligation_id)
    WHERE previous_link_id IS NULL;

CREATE UNIQUE INDEX uq_link_successor
    ON payment_link (previous_link_id)
    WHERE previous_link_id IS NOT NULL;
```

Nullable composite FKs use default MATCH SIMPLE only for optional associations (attempt or predecessor); mandatory owner and obligation FKs always apply. A non-null optional ID must match its full scope.

### 5.1 Unicode reference canonicalization

Freeze the trimming set to the Unicode White_Space code points U+0009–U+000D, U+0020, U+0085, U+00A0, U+1680, U+2000–U+200A, U+2028, U+2029, U+202F, U+205F and U+3000. Remove only the maximal leading and trailing runs of these characters, converting an empty result to NULL. Preserve all internal characters, case and code points, including zero-width space and BOM if present. Reject unsupported PostgreSQL text (such as NUL). Implement the identical explicit set in Java and database validation; do not rely on language-default trim/strip behavior or locale-dependent regexes. Use deterministic C collation and exact equality.

```sql
CHECK (
    external_upi_reference IS NULL OR
    (external_upi_reference <> '' AND
     external_upi_reference = btrim(
        external_upi_reference,
        U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000'
     ))
)
```

ABC123 and space-padded ABC123 conflict; abc123 is distinct. Blank input is absent. Reversal releases the active reference while preserving original normalized text. The manual request identity remains reserved across reversal.

### 5.2 Conditional integrity

Representative checks use explicit NULL tests because unknown CHECK results can pass. Apply the agreed nonblank policy to reasons as well.

```sql
CHECK (amount_paise > 0)

CHECK (
    (cancelled_at IS NULL AND cancelled_by IS NULL
     AND cancellation_reason IS NULL)
    OR
    (cancelled_at IS NOT NULL AND cancelled_by IS NOT NULL
     AND cancelled_by = collector_id AND cancellation_reason IS NOT NULL
     AND btrim(cancellation_reason) <> '' AND cancelled_at >= issued_at)
)

CHECK (
    (reversed_at IS NULL AND reversed_by IS NULL AND reversal_reason IS NULL)
    OR
    (channel IN ('MANUAL_CASH','MANUAL_UPI') AND reversed_at IS NOT NULL
     AND reversed_by IS NOT NULL AND reversed_by = collector_id
     AND reversal_reason IS NOT NULL AND btrim(reversal_reason) <> ''
     AND reversed_at >= recorded_at)
)

CHECK (
    (channel = 'SIMULATED' AND attempt_id IS NOT NULL
     AND simulated_reference IS NOT NULL AND manual_request_id IS NULL
     AND external_upi_reference IS NULL AND payment_date IS NULL
     AND recorded_by IS NULL)
    OR
    (channel IN ('MANUAL_CASH','MANUAL_UPI') AND attempt_id IS NULL
     AND simulated_reference IS NULL AND manual_request_id IS NOT NULL
     AND payment_date IS NOT NULL AND recorded_by IS NOT NULL
     AND recorded_by = collector_id
     AND (channel = 'MANUAL_UPI' OR external_upi_reference IS NULL))
)

CHECK (deadline_at = initiated_at + INTERVAL '5 minutes')
CHECK (
    (status = 'PENDING' AND resolved_at IS NULL AND failure_reason IS NULL)
    OR
    (status = 'SUCCEEDED' AND resolved_at IS NOT NULL
     AND resolved_at >= initiated_at AND resolved_at < deadline_at
     AND failure_reason IS NULL)
    OR
    (status = 'FAILED' AND resolved_at IS NOT NULL
     AND resolved_at >= initiated_at AND failure_reason IS NOT NULL
     AND ((failure_reason = 'TIMEOUT' AND resolved_at >= deadline_at)
       OR (failure_reason IN ('SIMULATED_FAILURE','ALREADY_PAID',
                             'OBLIGATION_CANCELLED')
           AND resolved_at < deadline_at)))
)

CHECK (
    (revoked_at IS NULL AND revoked_by IS NULL
     AND token_ciphertext IS NOT NULL AND octet_length(token_ciphertext) > 0
     AND encryption_key_id IS NOT NULL AND btrim(encryption_key_id) <> '')
    OR
    (revoked_at IS NOT NULL AND revoked_by IS NOT NULL
     AND revoked_by = collector_id AND revoked_at >= issued_at
     AND token_ciphertext IS NULL AND encryption_key_id IS NULL)
)
CHECK (previous_link_id IS NULL OR previous_link_id <> id)
CHECK (octet_length(token_digest) = 32)

CHECK (state IN ('READY','CLAIMED','COMPLETED','EXHAUSTED'))
CHECK (claim_count >= 0)
CHECK (
    (state = 'CLAIMED' AND claim_token IS NOT NULL AND lease_until IS NOT NULL)
    OR (state <> 'CLAIMED' AND claim_token IS NULL AND lease_until IS NULL)
)
CHECK ((state = 'COMPLETED') = (completed_at IS NOT NULL))
CHECK ((state = 'EXHAUSTED') = (exhausted_at IS NOT NULL))
CHECK ((last_error_code IS NULL) = (last_error_at IS NULL))
```

For simple nonblank examples above, replace space-only btrim with the explicit shared whitespace set when specifying implementation constraints.

### 5.3 Narrow database safeguard for immutable cycle terms

A BEFORE UPDATE OR DELETE row trigger on collection_cycle must reject deletion of activated cycles and changes to their id, collector_id, group_id, title, amount_paise, due_date, draft_version, created_at and activated_at after activation. Allow the one-way draft-to-activated update after transactional issuance and allow harmless operational metadata changes. Illustrative trigger condition for updates:

```sql
-- In the trigger body, after separately handling DELETE:
IF OLD.activated_at IS NOT NULL AND
   ROW(NEW.id, NEW.collector_id, NEW.group_id, NEW.title,
       NEW.amount_paise, NEW.due_date, NEW.draft_version,
       NEW.created_at, NEW.activated_at)
   IS DISTINCT FROM
   ROW(OLD.id, OLD.collector_id, OLD.group_id, OLD.title,
       OLD.amount_paise, OLD.due_date, OLD.draft_version,
       OLD.created_at, OLD.activated_at)
THEN
    RAISE EXCEPTION 'Activated cycle terms are immutable';
END IF;
```

The trigger protects the source of historical amounts and due dates. Frozen selections, issued names and associations, irreversible cancellation/reversal, terminal attempts and link lineage use restricted owner writes and conditional transitions under locks. Avoid duplicating the complete state machine in triggers.

| Invariant | Direct database safeguard | Domain transaction |
|---|---|---|
| Unique collector | Canonical email unique | Consistent normalization |
| No duplicate membership | Composite PK | Roster commands |
| Exactly one issued obligation per selection | FK and unique triple give at most one | Nonempty selection and exact-set issuance verification before commit |
| One active payment | Partial unique index | Current eligibility/full amount |
| One unresolved attempt | Partial unique index | Reuse or resolve before retry |
| One active UPI reference | Partial unique index | Normalize and validate |
| Reference reuse | Reversal removes active index entry | Only approved manual reversal |
| Manual replay | Unique owner/request ID including reversed | Compare immutable original details |
| No cross-owner association | Composite FKs | Owner-scoped authentication and reads |
| Positive money, mandatory audit | CHECKs and actor FK | Valid irreversible transition |
| Linear link replacement | Scoped self-FK, root/successor/current unique indexes | Latest endpoint, predecessor revoked, immutable linkage |
| Historical cycle terms | Trigger | Atomic activation |
| No paid/cancelled overlap | Structural checks within records | Shared obligation lock |
| Attempt/payment correspondence | Scoped FK and unique attempt ID | Success and payment commit together |
| Stable work and result | Unique work attempt and result IDs | Atomic creation and immutable result |
| Deadline | Fixed interval and state-shape checks | Wall clock after business locks |

## 6. Lifecycle state machines

```mermaid
stateDiagram-v2
    [*] --> Draft
    Draft --> Draft: Edit and review
    Draft --> Activated: Nonempty reviewed roster, atomic issuance
    Activated --> Activated: Repeated activation returns existing
```

Activated is terminal for configuration. Completion can change independently.

```mermaid
stateDiagram-v2
    [*] --> Outstanding: Issue by due date
    [*] --> Overdue: Issue after due date
    Outstanding --> Overdue: Following IST day
    Outstanding --> Paid: Accept full payment
    Overdue --> Paid: Accept late full payment
    Outstanding --> Cancelled: Cancel unpaid with reason
    Overdue --> Cancelled: Cancel unpaid with reason
    Paid --> Outstanding: Reverse manual by due date
    Paid --> Overdue: Reverse manual after due date
    Cancelled --> [*]
```

Derive status from cancellation existence, then active payment, then due date. Paid and cancelled together indicate an integrity defect. Pending attempts and failed attempts leave unpaid obligations payable. A simulated payment cannot be reversed.

```mermaid
stateDiagram-v2
    [*] --> Pending: Initiation
    Pending --> Pending: Repeated initiation or browser interruption
    Pending --> Succeeded: Eligible success before deadline
    Pending --> Failed: Failure or rejected success before deadline
    Pending --> Failed: Timeout at deadline
    Succeeded --> Succeeded: Trace later delivery
    Failed --> Failed: Trace later delivery
```

Terminal attempts never reopen. Retry creates a new identity and deadline. Manual confirmation, cancellation and link revocation leave the pending attempt subject to its original deadline and normal eligibility. If a manual record is reversed before a pending success is evaluated, current unpaid and uncancelled eligibility permits acceptance before the original deadline (DD-007).

```mermaid
stateDiagram-v2
    [*] --> ActiveManual: Confirm external full receipt
    [*] --> ActiveSimulated: Accept result
    ActiveManual --> Reversed: Reverse once with reason
    Reversed --> [*]
    ActiveSimulated --> [*]
```

Re-recording requires a new manual request and record. Payment acceptance and reversal are atomic.

```mermaid
stateDiagram-v2
    [*] --> Valid: Issue credential
    Valid --> Revoked: Revoke and remove recoverable material
    Valid --> Revoked: Regenerate with new successor
    Revoked --> [*]
```

Regeneration creates a new entity in Valid state and may follow a separately revoked endpoint. An old credential never reactivates. Valid links continue showing paid or cancelled status.

```mermaid
stateDiagram-v2
    [*] --> Ready: Persist with attempt
    Ready --> Claimed: Scheduled and eligible
    Claimed --> Completed: Business commit then acknowledge
    Claimed --> Ready: Technical retry or expired lease
    Claimed --> Exhausted: Claim budget exhausted
    Completed --> [*]
    Exhausted --> [*]
```

Technical exhaustion does not resolve the payment attempt. Timeout remains authoritative.

## 7. Transactions and locking

Use READ COMMITTED with explicit locks for commands. Use fresh statements after acquiring locks to observe the winning committed state. For coherent multi-statement reports use read-only REPEATABLE READ. See [PostgreSQL isolation](https://www.postgresql.org/docs/current/transaction-iso.html) and [locking](https://www.postgresql.org/docs/current/explicit-locking.html).

Global business lock order: source group, collection cycle, selected participant rows (if needed), obligation, link, attempt, payment, then audit inserts. Skip unneeded resources. Within each category use ascending ID order. Preliminary unlocked discovery supplies candidate IDs only. Revalidate scope and state under locks. Activated cycle terms can be read without a cycle lock. Group membership writers lock group before modifying membership; profile edits lock participant. Activation locks selected participants when capturing names, preventing concurrent profile edits from changing the captured values midway. Use FOR UPDATE for financial mutation or FOR SHARE for final read operations that must serialize against those locks. Queue claims never hold queue locks while requesting business locks.

```sql
SELECT id, cycle_id, cancelled_at
FROM payment_obligation
WHERE collector_id = :collector_id AND id = :obligation_id
FOR UPDATE;

-- Separate fresh statement after lock acquisition.
SELECT id, channel
FROM payment_record
WHERE collector_id = :collector_id AND obligation_id = :obligation_id
  AND reversed_at IS NULL;
```

### 7.1 Clock and protected decision

After relevant obligation and attempt locks and fresh eligibility reads, sample PostgreSQL clock_timestamp(). Compare decision_time < deadline_at. At equality timeout wins for an unresolved attempt. A protected success decided before deadline takes effect upon successful commit, even if commit completes later. Rollback invalidates the decision. Every retry samples time afresh. A result arriving at 04:58 but gaining the lock at 05:01 resolves timeout. Transaction-start now(), CURRENT_TIMESTAMP, browser time and enqueue time are insufficient. See [PostgreSQL time functions](https://www.postgresql.org/docs/current/functions-datetime.html).

### 7.2 Operation protocols

All operations below use READ COMMITTED and commit atomically unless otherwise specified.

| Operation | Locks in order | Rechecks and atomic effects | Conflict and retry |
|---|---|---|---|
| Draft edit | Group if roster validation, cycle | Owner, draft state, reviewed version, valid selected members; edit terms/selection and increment draft_version | Stale version or activated cycle rejected; refresh preview |
| Activation | Group, cycle, selected participants sorted | Revalidate source association, owner, reviewed version and current selected memberships, nonempty valid selection; capture issued names, issue exact obligations and initial links, verify complete set, freeze/activate | Already activated returns existing issuance; failed transaction leaves draft unchanged |
| Initiation | Obligation, exact link, pending attempt | Revalidate digest and unrevoked link, resolve expired attempt under clock, verify unpaid/uncancelled; return unresolved attempt or create new attempt and durable work | Same attempt/deadline while pending; eligible deliberate retry after failure gets new identity |
| Result | Obligation, original attempt | Verify original scope, read history and eligibility, sample clock, classify and resolve; insert payment on accepted success and record delivery atomically | Terminal outcome preserved; transient failure rolls back and retries |
| Manual confirmation | Obligation; existing active payment if needed | Resolve prior manual request before eligibility rejection, validate canonical original details or fresh eligibility/full amount/date/channel/reference; insert accepted record | Matching replay returns original record and current reversal state; conflicting key or reference rejected |
| Cancellation | Obligation | Unpaid and uncancelled, reason and actor; conditional update cancellation facts | Paid rejected; repeat cannot alter cancellation |
| Manual reversal | Obligation, target payment | Active manual record, reason and owner; conditional reversal update | Reject second reversal or simulated record; release active reference, preserve request ID |
| UPI reuse | Obligation, payment where needed | Unique index arbitrates across obligations; reversal releases association only on commit | Conflicting insert rejected after rollback; new intentional confirmation may retry after release |
| Link revoke | Obligation, exact link | Owner, exact link scope; set revocation facts and clear protected credential/key in same update | Repeated revoke returns existing state; never mutates original revocation |
| Link regenerate | Obligation, expected endpoint | Unpaid/uncancelled, expected latest endpoint; revoke/clear old credentials if valid and insert new successor atomically | Stale predecessor rejected; cannot revoke another request's fresh successor |
| Timeout | Obligation, original attempt | Still PENDING, wall clock >= deadline; conditional failed TIMEOUT | Terminal or unexpired unchanged; periodic retry |
| Payer status | Obligation, exact link, relevant attempt | Validate exact unrevoked credential; resolve expired pending attempt and retrieve current status/outcome | Revoked credential reveals nothing; valid replacement sees original attempt outcome |
| Reminder prepare/copy | Obligation, exact link | Owner, unpaid/uncancelled and exact reviewed valid link; prepare/copy content from protected credential | Block if paid/cancelled/revoked; prepare again after replacement |

A draft's newly added group members are never silently included in its reviewed selection. If a selected participant is removed, refresh the preview. A repeated activation can return existing issuance regardless of later roster edits. No issued debt exists in a draft.

Cancellation remains available during pending simulation. If payment wins, cancellation fails; if cancellation wins, all future fulfillment fails. Pending result remains subject to original timeout and rejection. Reversal changes derived totals and status using current IST date. An earlier attempt that remains pending may succeed after reversal under DD-007.

```mermaid
sequenceDiagram
    participant P as Payment
    participant C as Cancellation
    participant D as PostgreSQL
    P->>D: Lock obligation
    C->>D: Request same lock
    P->>D: Recheck eligibility and commit payment
    D-->>C: Lock acquired
    C->>D: Fresh active-payment query
    D-->>C: Already paid
    C-->>C: Reject cancellation
```

Link initiation and revocation share the same obligation-first order. Initiation that wins before revocation retains its original attempt. Revocation that wins blocks old-link initiation and access. A response authorized before revocation may already be in transit. Reminder checks apply at final server-side copy authorization; later external sharing is outside Anvaya's control.

### 7.3 Manual request idempotency

Each intentional manual confirmation carries a stable UUID manual_request_id chosen before first submission and reused for technical retries. The collector-scoped unique index includes reversed rows. Compare the immutable original obligation ID, amount, channel, entered payment date, normalized optional UPI reference and collector with the submitted details. Matching replay returns the original payment identity and its current state even when reversed or the obligation is now cancelled/paid. It must bypass current payable eligibility checks, because it has no new financial effect. Changed details with a reused ID are a domain conflict. A new intentional confirmation, including re-recording after reversal, requires a fresh identity and current eligibility.

Under the obligation lock, look up the request identity within the collector. Cross-obligation reuse may race because different obligations have different locks. The unique index arbitrates. If insertion fails, roll back and start a fresh transaction, query the winning request and compare original details. Matching replay remains harmless; different obligation or other changed data is rejected. Scope all lookups by authenticated collector and verify submitted obligation ownership before responding. Reversal never deletes or changes request identity. The precise HTTP contract is deferred.

### 7.4 Result classification and disposition

Received outcome is the simulation fact (SUCCESS or FAILURE). Classification describes the delivery relative to original attempt history. Disposition describes what happened to business state. Evaluate under the original obligation and attempt locks, using committed result_delivery rows, stable result identity and the original work's planned outcome. The trusted simulator supplies the expected identity and outcome; controlled conflict scenarios can deliver alternative IDs/outcomes.

Apply classification precedence:
1. DUPLICATE if an earlier committed delivery for this attempt has the same result_id and received_outcome, regardless of its business disposition.
2. CONFLICTING if the identity/outcome pair is new and disagrees with the original stable result identity or planned outcome, or with a previously observed outcome for that same result identity. Preserve the actual pair.
3. LATE for an otherwise first matching delivery to an attempt already finalized or whose deadline has passed.
4. FIRST for the remaining first matching delivery to an unresolved attempt before deadline.

Classification is independent of business transition. For any terminal attempt, record PRESERVED_TERMINAL. For any still-pending attempt at/after deadline, resolve TIMEOUT and record TIMED_OUT. Before deadline, apply the approved eligibility rules to the first trusted delivery, including controlled conflict scenarios. The normal worker always delivers its persisted canonical identity and outcome. A previously committed delivery implies a terminal attempt, because history and transition commit atomically. A duplicate on a pending attempt would indicate an integrity defect requiring investigation. A first matching delivery observed at/after deadline is LATE/TIMED_OUT. Every committed delivery remains independently auditable. The second identical SUCCESS after REJECTED_PAID is DUPLICATE/PRESERVED_TERMINAL even though the attempt status is FAILED.

| Current condition | Disposition / financial effect |
|---|---|
| Terminal | PRESERVED_TERMINAL |
| Pending at/after deadline | TIMED_OUT, fail timeout |
| Pending before deadline, trusted failure | ACCEPTED_FAILURE, fail simulated failure |
| Pending before deadline, trusted success already paid | REJECTED_PAID, fail with reason |
| Pending before deadline, trusted success cancelled | REJECTED_CANCELLED, fail with reason |
| Pending before deadline, trusted success eligible | ACCEPTED_SUCCESS, successful attempt and one payment |

### 7.5 Rollback and deadlock recovery

PostgreSQL uniqueness errors (SQLSTATE 23505) abort a transaction until rollback or appropriate savepoint recovery. Prefer full rollback across Spring transaction boundaries. Translate the named index/constraint after rollback; use a fresh transaction for request replay, fetching the winning activation/attempt/link, or required rejected-result history. Result processing must reacquire locks and re-evaluate deadline, eligibility and classification; never assume a technical failure implies business rejection. Leave work unacknowledged if the database is unavailable.

A duplicate UPI reference yields a scoped business rejection. A manual request conflict follows Section 7.3. An unexpected generated reference/token collision can be regenerated in a bounded fresh attempt without changing accepted facts. Business rejection is terminal for that command. See [PostgreSQL transactions](https://www.postgresql.org/docs/current/tutorial-transactions.html).

Prevent deadlocks by avoiding link-first, attempt-first and queue-first financial locking, avoiding multi-obligation writes, acquiring batch locks in deterministic order, and keeping locks short with no external calls. Retry deadlock victims (40P01), serialization failures (40001) and configured transient lock failures using bounded fresh transactions with jitter (initially up to three immediate attempts). Revalidate authorization, state and deadline every time. Queue recovery handles longer technical failures.

## 8. Durable asynchronous processing

Persist attempt and exactly one work instruction in the same initiation transaction. The server chooses planned outcome once, generates stable result_id, schedules available_at using the configured simulation delay and records initialized work as READY. Technical retries retain the same result ID, outcome and deadline. Business retries have distinct attempt and work identities. Each committed delivery has its own row ID. Only trusted internal simulation delivery enters the result processor.

```mermaid
sequenceDiagram
    participant A as Application
    participant D as PostgreSQL
    participant W as Worker
    A->>D: Lock obligation and link, insert attempt and work
    A->>D: Commit initiation
    W->>D: Claim ready work in short transaction
    W->>D: Commit claim
    W->>A: Deliver stable result
    A->>D: Lock obligation and attempt, evaluate clock
    A->>D: Commit outcome, payment and history
    W->>D: Acknowledge with claim token and lease
    W->>D: Commit acknowledgment
```

At-least-once delivery with exactly-once business effect relies on idempotent terminal processing and uniqueness. Finite retries can exhaust under persistent technical failure; retain diagnostic work for controlled recovery and independently resolve financial timeout. No exactly-once message-delivery guarantee.

### 8.1 Claim and scheduling

Operational defaults are configurable: poll every second, 30-second lease, five maximum claims, backoff of 2, 4, 8 and 16 seconds with bounded jitter, timeout discovery and lease recovery every five seconds. Use small bounded batches, initially one claim per worker and bounded recovery/timeout candidate batches. The five-minute business deadline is fixed and cannot be extended by configuration.

```sql
WITH candidate AS (
    SELECT id
    FROM simulation_work
    WHERE state = 'READY' AND available_at <= clock_timestamp()
      AND claim_count < :maximum_claims
    ORDER BY available_at, id
    LIMIT :batch_size
    FOR UPDATE SKIP LOCKED
)
UPDATE simulation_work AS w
SET state = 'CLAIMED', claim_token = :fresh_claim_token,
    lease_until = clock_timestamp() + INTERVAL '30 seconds',
    claim_count = claim_count + 1, updated_at = clock_timestamp()
FROM candidate AS c
WHERE w.id = c.id
RETURNING w.*;
```

Use a fresh token per claim (initial batch size one; for larger batches generate one token per row or guard by work ID plus unique batch claim token). Commit immediately. [SKIP LOCKED](https://www.postgresql.org/docs/current/sql-select.html) is reserved for queue processing. No business decisions occur while queue locks are held.

### 8.2 Recovery, retries and acknowledgment

Discover CLAIMED rows with expired lease ordered by lease_until,id using bounded FOR UPDATE SKIP LOCKED. Under the queue lock recheck state and lease with database clock, clear claim and reschedule READY with backoff if claims remain, otherwise set EXHAUSTED and exhausted_at. Record safe diagnostic code/time. Technical failure by owning worker uses the same conditional transition guarded by current claim token and unexpired lease. READY rows that become over-budget after configuration changes are marked exhausted by a bounded maintenance pass. No technical transition changes attempt deadline or outcome.

After business commit (including recorded rejection, duplicate, conflict or timeout), acknowledge:

```sql
UPDATE simulation_work
SET state = 'COMPLETED', completed_at = clock_timestamp(),
    claim_token = NULL, lease_until = NULL, updated_at = clock_timestamp()
WHERE id = :work_id AND state = 'CLAIMED'
  AND claim_token = :claim_token
  AND lease_until > clock_timestamp();
```

Zero updated rows means lost ownership. An expired worker may still deliver after a new claim; financial idempotency handles this independently. Conflicting deliveries are auditable and never change the persisted canonical work identity or outcome.

| Failure | Recovery |
|---|---|
| Before initiation commit | No orphan attempt/work |
| After initiation commit | Work survives restart |
| After claim commit | Expired lease recovered |
| During financial transaction | Rollback, work unacknowledged |
| After business commit before ack | Redelivery preserves terminal outcome and records occurrence |
| During ack or stale worker returns | Conditional ownership prevents overwrite |
| Service unavailable beyond deadline | Timeout sweep or access resolves failed attempt |
| Exhausted retries | Preserve diagnostics, permit controlled operational recovery with same result identity; never extend deadline |

Timeout scanner discovers candidate IDs using pending-deadline index without taking attempt row locks, then resolves one obligation at a time with normal business locks and fresh clock. On-access resolution follows the same rules. A database failure before result history commits may leave no durable occurrence for that execution; unfinished work and technical diagnostics enable retry. Retain each committed business processing occurrence.

Monitor ready depth, oldest available work, lease expirations, retries/exhaustion, processing latency, overdue pending attempts, dispositions, lock waits and deadlocks. Keep sensitive details out of logs.

## 9. Reconciliation and queries

For issued obligations, active expected sums uncancelled amounts including paid; collected sums active accepted payments; outstanding sums unpaid uncancelled amounts; overdue is the unpaid subset with due_date < current IST date; historical cancelled sums cancelled issued amounts. Completion is 100 * collected / expected for positive expected, otherwise N/A — No active obligations. Draft previews multiply selected count by configured amount with no completion figure. Outstanding status excludes Overdue; outstanding amount includes both. Reversed records and pending/failed attempts contribute zero collected value.

Invariants: expected = collected + outstanding; 0 <= overdue <= outstanding; 0 <= collected <= expected; expected + cancelled = original issued amount.

Use one coherent statement snapshot and one IST date, or a read-only REPEATABLE READ transaction with a single captured date for multiple coordinated reads. Never authorize commands using an old report snapshot.

```sql
WITH business_date AS MATERIALIZED (
    SELECT (clock_timestamp() AT TIME ZONE 'Asia/Kolkata')::date AS today
), totals AS (
    SELECT c.id AS cycle_id,
       COALESCE(SUM(c.amount_paise) FILTER (
           WHERE o.cancelled_at IS NULL), 0) AS expected,
       COALESCE(SUM(p.amount_paise) FILTER (
           WHERE o.cancelled_at IS NULL), 0) AS collected,
       COALESCE(SUM(c.amount_paise) FILTER (
           WHERE o.cancelled_at IS NULL AND p.id IS NULL), 0) AS outstanding,
       COALESCE(SUM(c.amount_paise) FILTER (
           WHERE o.cancelled_at IS NULL AND p.id IS NULL
             AND c.due_date < b.today), 0) AS overdue,
       COALESCE(SUM(c.amount_paise) FILTER (
           WHERE o.cancelled_at IS NOT NULL), 0) AS cancelled
    FROM collection_cycle c
    JOIN payment_obligation o
      ON o.collector_id = c.collector_id AND o.cycle_id = c.id
    LEFT JOIN payment_record p
      ON p.collector_id = o.collector_id AND p.obligation_id = o.id
     AND p.reversed_at IS NULL
    CROSS JOIN business_date b
    WHERE c.collector_id = :collector_id AND c.activated_at IS NOT NULL
    GROUP BY c.id
)
SELECT *, 100::numeric * collected / NULLIF(expected,0) AS completion_percentage
FROM totals;
```

Ten obligations of ₹500 after shared due date:

| Scenario | Expected | Collected | Outstanding | Overdue | Cancelled | Completion |
|---|---:|---:|---:|---:|---:|---:|
| Six paid | ₹5,000 | ₹3,000 | ₹2,000 | ₹2,000 | ₹0 | 60% |
| Cancel one unpaid | ₹4,500 | ₹3,000 | ₹1,500 | ₹1,500 | ₹500 | 66.67% |
| Cancel all four unpaid | ₹3,000 | ₹3,000 | ₹0 | ₹0 | ₹2,000 | 100% |
| All ten cancelled while unpaid | ₹0 | ₹0 | ₹0 | ₹0 | ₹5,000 | N/A |

| Query pattern | Supporting index or plan |
|---|---|
| Dashboard cycles and totals | Owner/cycle creation index; grouped facts |
| Cycle details | Unique obligation selection triple and active payment index |
| Participant dues across cycles | Obligation owner/participant/cycle |
| Payment and correction history | Payment owner/obligation/recorded_at/id |
| Latest attempt | Unique owner/obligation/attempt_number |
| Attempt result audit | Delivery owner/attempt/time/id, result pair |
| Unpaid and overdue | Uncancelled obligations anti-join active payment; cycle due_date index |
| Cancelled history | Cycle ownership key; add partial index only if measured |
| Credential lookup | Unique digest |
| Expired attempts | Pending deadline/id |
| Ready work | Partial available_at/id |
| Abandoned claims | Partial lease_until/id |
| Manual request lookup | Collector/request unique index including reversed |

```sql
CREATE INDEX ix_pending_deadline ON payment_attempt (deadline_at,id)
    WHERE status = 'PENDING';
CREATE INDEX ix_ready_work ON simulation_work (available_at,id)
    WHERE state = 'READY';
CREATE INDEX ix_abandoned_work ON simulation_work (lease_until,id)
    WHERE state = 'CLAIMED';
```

Avoid multiplying aggregate rows by joining attempts, reversals or delivery history into the totals query. Use bounded pagination, explicit projections and measured query plans. Watch ORM N+1 reads, queue churn, long locks and unnecessary indexes. NFR-008 target is at least 95% of common interactive operations within two seconds with 100 participants, 12 cycles and five users. Measure asynchronous latency independently. No premature caching or denormalized counters.

## 10. Security, privacy and retention

Obtain collector ID from authenticated server context and scope every query and nested write. Composite FKs protect association integrity; they cannot prevent unscoped reads. Separate schema migration and runtime privileges, restrict writers and audit updates. RLS remains optional after guest and worker policies are understood.

Use adaptive password hashes via Spring Security, with no recoverable passwords. Session details and credential configuration belong to security design. Generate opaque link tokens with at least 128 bits of entropy, preferably 256. Store a 32-byte cryptographic lookup digest (SHA-256 candidate) and authenticated encrypted token envelope for active links, using standard libraries and separately managed keys. Include appropriate nonce/authentication metadata in the envelope and a key identifier. Revoke and clear ciphertext, key ID and any recoverable token metadata atomically. Preserve digest, owner, identity, timestamps and predecessor lineage. Active links require recoverable material. Never decrypt revoked credentials. PostgreSQL MVCC, WAL and backups may retain older physical versions until maintenance and retention policies take effect; security design must address protected backup access, key lifecycle and historical copies. Logical revoked rows contain no recoverable credential material.

Payer projection includes necessary collector display identity, title, abbreviated issued participant name or short label, amount, due date, obligation status and applicable attempt outcome. Exclude full participant identification when unnecessary, all contacts, other records, credentials, private correction reasons, manual UPI references and worker diagnostics. Invalid/revoked links disclose no obligation data. Redact secrets and sensitive personal information from logs, traces and errors.

Retain mandatory business history including frozen selections, issued names, accepted records, request IDs, cancellation/reversal and result history, and link lineage. No arbitrary legal retention duration has been established. Group membership can be removed. Technical retention for completed work and backup/key management are subsequent operational and security decisions.

## 11. Validation matrix

Use JUnit and Testcontainers with real PostgreSQL, independent connections, explicit transaction barriers and fault injection. These are 46 planned scenarios. No execution results are claimed.

| ID | Planned scenario and expected assertion | PRD mapping |
|---|---|---|
| DB-001 | Concurrent canonical email registration creates one collector | FR-001 |
| DB-002 | Duplicate group membership fails; other group permitted | FR-006 |
| DB-003 | Concurrent activation of ten selections creates ten obligations and initial links | FR-013, EC-018 |
| DB-004 | Activation interruption rolls back partial issuance | FR-013, FR-057, NFR-006 |
| DB-005 | Activated term mutation/deletion blocked by database safeguard; frozen associations preserved | FR-014, EC-021 |
| DB-006 | Roster changes preserve old cycles and independent dues | FR-008, FR-012 |
| DB-007 | Stale preview, removed selection or empty roster cannot activate | FR-011, FR-015, EC-017 |
| DB-008 | Concurrent initiation returns one attempt and one work with same deadline | FR-024 |
| DB-009 | Concurrent duplicate success produces one payment and delivery history | FR-026, FR-043 |
| DB-010 | Failure after accepted success preserves outcome and classifies conflict | FR-043 |
| DB-011 | Manual payment wins against simulated success; trace rejected result | FR-044 |
| DB-012 | Simulated success wins against manual confirmation | FR-032, FR-044 |
| DB-013 | Payment/cancellation in both winning orders preserves exclusion | FR-058, FR-044 |
| DB-014 | Cancellation while pending blocks fulfillment and reminder | FR-058, EC-024 |
| DB-015 | Concurrent duplicate UPI references across obligations create at most one association | FR-045 |
| DB-016 | Exact case, internal characters, all defined Unicode trim characters, blank and non-whitespace edge characters | FR-045, EC-045 |
| DB-017 | Same reference under separate collectors does not conflict | FR-045 |
| DB-018 | Reversal preserves original receipt and releases reference | FR-046–048 |
| DB-019 | Concurrent reversal and reference reuse, including rollback, preserve uniqueness | FR-045–048 |
| DB-020 | Missing reason, simulated reversal and second reversal rejected | FR-046–047 |
| DB-021 | Success waits behind lock across deadline, times out with no payment | FR-025, EC-042 |
| DB-022 | Protected success before deadline remains successful after commit past deadline | FR-025–026 |
| DB-023 | Timeout and retry preserve original terminal outcome on late original success | FR-027, FR-043 |
| DB-024 | Revocation wins initiation race; old link discloses nothing | FR-020, FR-022 |
| DB-025 | Initiation wins revocation race; original attempt remains processable | FR-022 |
| DB-026 | Concurrent regeneration creates one valid successor and linear lineage | FR-022 |
| DB-027 | Final reminder copy blocked after payment, cancellation or revocation | FR-050–053 |
| DB-028 | Crash after claim recovers expired lease | FR-059, NFR-012 |
| DB-029 | Crash after financial commit before ack redelivers idempotently | FR-043, FR-059 |
| DB-030 | Stale worker cannot acknowledge new claim | NFR-006, NFR-012 |
| DB-031 | Exhaustion preserves diagnostics and fixed deadline | FR-025, NFR-007 |
| DB-032 | Direct cross-collector FKs reject invalid associations | NFR-002 |
| DB-033 | Guessed identifiers and unowned nested reads/writes denied | NFR-001–003 |
| DB-034 | Totals match approved payment/cancellation/reversal examples, including N/A | FR-035–040, FR-048 |
| DB-035 | Concurrent reporting reads preserve coherent totals | FR-036, NFR-006 |
| DB-036 | IST midnight, late payment and past-due activation | FR-037 |
| DB-037 | Equal payment timestamps still have distinct simulated references | FR-028 |
| DB-038 | Partial/overpayment, invalid channel/field combinations, overflow-safe preview and aggregate precision | FR-011, FR-031–032, FR-036 |
| DB-039 | Restart across deadline restores failed attempt with original times | FR-025, FR-027, NFR-012 |
| DB-040 | Payer projection and logs omit contact, credentials and unrelated records | FR-019–020, NFR-003–005 |
| DB-041 | Profile name change leaves immutable issued name and participant ID; new cycle captures updated name | FR-008, FR-014, FR-038 |
| DB-042 | Pending simulation succeeds after intervening manual confirmation/reversal before original deadline; terminal attempts cannot reopen | FR-026, FR-043–044, FR-046–048 |
| DB-043 | Concurrent matching manual replay and replay after reversal return original identity without new effect; fresh identity permits intentional eligible re-recording | FR-029–032, FR-045–048, NFR-006 |
| DB-044 | Conflicting manual request reuse across details/obligations rejected even after reversal; concurrent cross-obligation use has one winner; separate collector unaffected | FR-032, FR-044–047, NFR-002 |
| DB-045 | Repeated SUCCESS previously rejected for prior payment is DUPLICATE with preserved failed outcome; conflicting same-ID changed outcome and late original result distinguished; timeout precedence | FR-043, FR-060, EC-035, EC-041 |
| DB-046 | Revoke/regenerate clears encrypted material and key ID atomically, retains digest/lineage, active shape enforced, rollback retains original valid link | FR-020, FR-022, NFR-003–004 |

For DB-021, hold obligation lock in connection A, start result B before deadline, confirm B is waiting, release A at/after deadline and assert B records timeout. Use both winning orders for financial and link races. Inject failures between obligation/link insertion, attempt/work insertion, attempt/payment/history writes, reversal/cancellation update and commit, claim and processing, and business commit and acknowledgment. Verify complete prior or complete new state. Inspect database constraint names and rollback, never continue an aborted transaction.

Read-only integrity checks should detect activated selections missing obligations, draft issuance, obligations missing initial links, active payment on cancelled obligation, mismatched payment amount, success without payment, pending without work, unresolved expired attempts, invalid link lineage or revoked material, and exhausted work. Investigate discrepancies without silent financial repair. Query performance and recovery tests must use representative fictional data and the approved workload. UI/browser and security acceptance remain part of the complete P0 suite.

## 12. Approved domain design decisions

| ID | Considered alternatives | Approved decision and rationale |
|---|---|---|
| DD-001 | UUID or numeric ordinary keys | BIGINT identity; UUIDs for independently generated result/reference/request/claim identities. Compact keys for one database; preserve exact precision in future API. |
| DD-002 | Duplicate obligation terms/counters or derive | Inherit immutable cycle terms and calculate totals directly. Avoid drift with an extra relational join. |
| DD-003 | Discard selection or retain | Retain frozen selections to verify exact issuance. |
| DD-004 | Current profile only or snapshot | Immutable participant_name_at_issue plus identity. Preserve historical display with no contact snapshot. |
| DD-005 | Multiple active links or linear replacements | At most one unrevoked credential and linear lineage. Simpler validity and audit. |
| DD-006 | Full database state machine or protected domain transactions | PostgreSQL constraints, locked conditional operations and narrow activated-cycle trigger. Preserve history with limited duplication. |
| DD-007 | Invalidate attempt upon manual payment or evaluate at result time | Current eligibility after valid reversal and protected decision before original deadline. Terminal attempts never reopen. |
| DD-008 | Unbounded retries or bounded recoverable claims | Configurable five claims, 30-second lease, bounded jitter/backoff and batches. Fixed business deadline independent of operations. |
| DD-009 | Case-sensitive or canonical email | Consistent case-insensitive canonical identity across registration/login. |
| DD-010 | Default string trimming or explicit shared Unicode set | Explicit White_Space set, case and internal characters preserved, blank becomes NULL. Consistent PostgreSQL and Java comparison. |

Finalization also approved manual request idempotency across reversed records, history-based result classification, irreversible removal of recoverable revoked-token fields, exact identifier and money handling and six additional validation scenarios. All approved DISC-001, REQ-001 and ARCH-001 decisions remain governing.

## 13. Remaining design dependencies

- API design — precise HTTP request identity/replay/conflict contract, exact BIGINT and paise serialization across Java and TypeScript, guest status and collector operations.
- Security design — supported email syntax and canonicalization implementation, password/session configuration, credential generation, authenticated encryption envelope and digest, key separation/rotation, physical historical credential copy protection, authorization and redaction.
- Engineering foundation — pin supported PostgreSQL/Spring Boot/Java/dependency versions, define Liquibase migrations from the schema, runtime privileges, Unicode fixtures, operational configuration, Docker/CI, database integration and acceptance test implementation.
- Validation — execute all approved P0 criteria, concurrency/failure scenarios, security tests and measured workload tests. No test or implementation results are claimed here.

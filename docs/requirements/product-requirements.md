# REQ-001 — Product Requirements Document

**Product:** Anvaya  
**Version:** 1.0  
**Status:** Approved  
**Date:** 19 December 2026  
**Primary source:** [DISC-001 — Product Discovery and Problem Understanding](../discovery/problem-understanding.md)

This document incorporates the product owner's approval of D-001 through D-007 and R-001 through R-006. Section 15 records the resolved decisions. Product success targets and unvalidated discovery hypotheses remain subject to validation.

## 1. Product overview

Anvaya is a collection management platform for individuals, informal collectors and small organizations collecting money from a known roster. Independent tuition teachers and other recurring fee collectors are the initial audience. The same domain-neutral workflow supports group trips, small events and straightforward housing society dues.

Collectors reuse participant groups, configure and activate collection cycles, issue individual full-payment obligations, share private payment links and track simulated online and manually recorded external payments in a unified dues view.

| Concept | Definition |
|---|---|
| Collector | Account holder responsible for managing collections. |
| Participant | Person or entity for whom a payment obligation is issued. |
| Payer | Person paying on behalf of a participant, potentially the participant themselves. |
| Group | Reusable roster of participants. |
| Collection cycle | Draft or activated instance of a collection with a title, uniform amount and due date. |
| Payment obligation | Individual amount owed by a participant within an activated cycle. |
| Payment attempt | An individual simulated online payment initiation, with a recorded pending, successful or failed processing outcome and a five-minute pending timeout. |
| Simulated result | An asynchronously received outcome for a payment attempt. Deliveries may repeat. |
| Payment record | Record of a successfully accepted simulated payment or manually confirmed external payment; a manual record may later be reversed. |
| Payment link | Private, unguessable, revocable link associated with one obligation. |

For example, a tutor activates a monthly fee cycle for 20 students at ₹1,000 each. Anvaya issues 20 obligations totaling ₹20,000 and tracks their individual status and payments. Cancelled obligations remain in history and are excluded from active dues calculations.

## 2. Product objectives and goals

| ID | Objective |
|---|---|
| OBJ-001 | Reduce repeated collection setup effort through reusable participant groups. |
| OBJ-002 | Provide accurate participant-level tracking across independent collection cycles. |
| OBJ-003 | Consolidate simulated online, cash and external UPI payment records. |
| OBJ-004 | Reduce reconciliation errors and duplicate payment records. |
| OBJ-005 | Help collectors identify outstanding and overdue obligations. |
| OBJ-006 | Reduce incorrect reminders through current payment-status information. |
| OBJ-007 | Provide a simple, private payment-request experience for payers. |
| OBJ-008 | Demonstrate a complete collection lifecycle achievable by a solo developer. |

The primary product hypothesis is that reusable rosters and unified payment tracking reduce collection-management effort. Discovery identified this hypothesis for validation; primary user research and comparative outcome measurements are still pending.

## 3. Non-goals

The initial MVP excludes:

- Real-money payment processing, settlement, refunds, live UPI or payment gateway integrations, wallets, escrow and stored balances.
- KYC and bank account verification.
- Partial payments, installments, discounts, full expense splitting and peer-to-peer settlements.
- Automatic cycle generation and automated or scheduled reminder delivery.
- Automated bank reconciliation, advanced analytics, accounting and domain-specific school, event or society administration.
- Multi-level organizational approval workflows.

## 4. Target audience and user personas

| Persona | Needs and challenges | Collection pattern |
|---|---|---|
| Independent tuition teacher (primary) | Reuse student rosters, reconcile cash and UPI receipts, identify unpaid fees and reduce follow-up effort. | Monthly or periodic |
| Other recurring fee collector (primary) | Repeat collection setup and reliable tracking across payment methods. | Recurring |
| Trip organizer (secondary) | Track fixed contributions from known travelers. | One-time |
| Small event organizer (secondary) | Confirm participant payment status before a deadline. | One-time or repeated |
| Housing society collector (secondary) | Track straightforward maintenance contributions. | Recurring |
| Parent or participant (payer) | Understand the sender, payment purpose, collection period, amount due and payment outcome. | On demand |

These personas represent discovery hypotheses. Pain severity, behavior and willingness to adopt Anvaya require validation.

## 5. User roles and responsibilities

### 5.1 Collector

An authenticated collector owns and manages their own participants, groups and collections. They configure drafts, activate cycles, cancel unpaid obligations with a reason, manage individual payment links, record external full payments, reverse incorrect manual records, review payment history and prepare reminders.

### 5.2 Payer

A payer opens a private, unguessable individual payment link without registration. They can review the minimum information needed to understand and pay their own request, initiate a simulated payment where eligible and recover the latest recorded outcome when reopening a valid link.

Payers have no collector management access or access to other participants' information. Possession of a valid link permits viewing its individual request; revocation removes that link's access.

## 6. Functional requirements

**Priorities**

- P0 — essential for the MVP and its acceptance.
- P1 — valuable enhancement after the P0 scope is complete.
- P2 — future enhancement outside the initial release commitment.

### 6.1 Collector registration and authentication

| ID | Requirement | Priority |
|---|---|---|
| FR-001 | Allow collector registration using email and authentication credentials. | P0 |
| FR-002 | Allow registered collectors to sign in and sign out. | P0 |
| FR-003 | Restrict collection-management functionality to authenticated collectors. | P0 |
| FR-004 | Allow collectors to recover account access. | P1 |

### 6.2 Participant and group management

| ID | Requirement | Priority |
|---|---|---|
| FR-005 | Allow collectors to create, view and update participants with a name and optional contact details. | P0 |
| FR-006 | Allow collectors to create named groups and manage membership without duplicate membership. | P0 |
| FR-007 | Allow existing groups to be reused across multiple cycles. | P0 |
| FR-008 | Allow removal from active groups while preserving previously issued obligations and their history. | P0 |
| FR-009 | Support bulk participant import. | P1 |
| FR-010 | Support participant search and filtering. | P1 |

### 6.3 Collection cycle management

| ID | Requirement | Priority |
|---|---|---|
| FR-011 | Allow collectors to create a one-time collection draft with a title, group, uniform positive amount and due date. | P0 |
| FR-012 | Allow collectors to initiate a new repeat collection using the current reusable group roster. | P0 |
| FR-013 | Generate exactly one full-payment obligation per selected participant when a draft is activated; repeated activation must not duplicate obligations. | P0 |
| FR-014 | Freeze the activated cycle title, amount, participant associations, due date and original cycle associations. | P0 |
| FR-015 | Allow collectors to review the configured participants, uniform amount, expected total and due date before activation. | P0 |
| FR-016 | Allow participant-specific obligation amounts before activation. | P1 |
| FR-017 | Automatically generate future recurring cycles. | P2 |
| FR-057 | Allow collectors to modify the draft title, participant selection, amount and due date before activation. Drafts have no issued payable obligations. | P0 |
| FR-058 | Allow irreversible cancellation of an issued unpaid obligation with a mandatory reason. Preserve the obligation and cancellation actor, timestamp and reason; exclude it from active amounts and prevent payment and reminders. Mistaken cancellation requires a new collection or obligation issued through a new cycle. | P0 |

A new cycle uses the current group membership. Membership changes after activation apply to subsequent cycles; existing issued obligations can be cancelled while unpaid. The title, amount, participant associations and due date are fixed after activation. Activation with a past due date is permitted; unpaid issued obligations are immediately overdue. The title may communicate the collection period. Separate period and recurrence metadata fields are unnecessary in the MVP.

### 6.4 Private payment links

| ID | Requirement | Priority |
|---|---|---|
| FR-018 | Generate a private, unguessable, shareable link for each issued obligation. Permit payer access without registration. | P0 |
| FR-019 | On a valid link, display only necessary request information: collector identity, abbreviated participant name or appropriate short label, collection title, amount, due date, obligation status and applicable payment outcome. Never expose participant contact details. | P0 |
| FR-020 | Restrict a link to its individual obligation; invalid or revoked links must expose no obligation information. | P0 |
| FR-021 | Prevent payment initiation or fulfillment against a paid or cancelled obligation. | P0 |
| FR-022 | Allow collectors to revoke a payment link and regenerate a replacement for an eligible obligation. Revocation or replacement immediately prevents access and new initiation through the old link; already initiated attempts remain subject to normal result processing and eligibility rules. | P0 |
| FR-023 | Support configurable payment-link expiry. | P2 |

### 6.5 Simulated online payment processing

| ID | Requirement | Priority |
|---|---|---|
| FR-024 | Allow simulated full-payment initiation against an outstanding or overdue obligation through a valid link. Repeated or concurrent initiation while a simulated attempt for that obligation is pending returns the existing pending attempt without creating another or resetting its timeout. | P0 |
| FR-025 | Support pending, successful and failed simulated attempt outcomes. An unresolved pending attempt becomes failed with a timeout reason five minutes after initiation. Browser closure or interruption alone does not cause failure. | P0 |
| FR-026 | On acceptance of a successful simulated result before its deadline, automatically create a successful payment record and fulfill its associated obligation exactly once. | P0 |
| FR-027 | Permit retry after recorded failure, including timeout, while the obligation remains eligible. Reopening a valid link recovers the current obligation status and latest recorded attempt outcome, including an expired attempt's timeout failure. | P0 |
| FR-028 | Assign a unique payment reference and recorded timestamp to each successfully accepted simulated payment. Timestamps may coincide. | P0 |
| FR-059 | Support asynchronous receipt of simulated results, including repeated deliveries for the same attempt. Demonstrate result processing independently of the payer's active browser session. | P0 |
| FR-060 | Maintain distinct attempt identities and outcomes, initiation timestamps and deadlines, associated obligations and result-processing history sufficient to identify repeated, rejected or conflicting results. Failed and pending attempts create no successful payment record. | P0 |

Before its deadline, a pending attempt whose success result cannot fulfill its obligation because it was already paid or cancelled resolves as failed with a recorded rejection reason. The received simulated result remains identifiable in history. At the five-minute deadline, an unresolved simulated attempt fails with a timeout reason. Any later result for a finalized attempt is traceable and leaves the terminal outcome unchanged.

### 6.6 Manual payment recording

| ID | Requirement | Priority |
|---|---|---|
| FR-029 | Allow collectors to confirm a full payment received externally against a selected outstanding or overdue obligation. | P0 |
| FR-030 | Support cash and external UPI as manual payment methods. | P0 |
| FR-031 | Capture payment amount, collector-entered payment date, payment method, optional external reference, recording collector and recorded timestamp. | P0 |
| FR-032 | Validate the full amount and current obligation eligibility at confirmation; reject payment of an already paid or cancelled obligation. | P0 |
| FR-033 | Identify simulated online and manually recorded cash or external UPI payments clearly in history. | P0 |
| FR-034 | Allow supporting payment evidence attachments. | P2 |

| Aspect | Simulated online | Manual cash or external UPI |
|---|---|---|
| Initiated by | Payer | Collector |
| Outcome source | Asynchronously received simulation result | Collector's confirmation of external receipt |
| Attempt lifecycle | Pending, successful or failed | Direct confirmation and validation |
| Active payment record | Created automatically on accepted success | Created on valid collector confirmation |
| Reference | Unique simulated payment reference | Payment record identity and optional external UPI reference |
| Correction | Duplicate or conflicting results handled through result processing | Auditable reversal and re-recording |
| Money movement | Simulated only | Occurs outside Anvaya |

### 6.7 Payment tracking and reconciliation

| ID | Requirement | Priority |
|---|---|---|
| FR-035 | Display the current obligation status: outstanding, overdue, paid or cancelled. Display attempt outcomes separately. | P0 |
| FR-036 | Calculate active expected, collected, outstanding and overdue amounts, and completion rate according to Section 9.5. | P0 |
| FR-037 | Identify unpaid, uncancelled obligations as overdue from the day after the due date in India Standard Time (IST); allow late payment. | P0 |
| FR-038 | Display obligation and cycle history, including attempts, accepted payments, reversals and cancellations as applicable. | P0 |
| FR-039 | Allow filtering by paid, outstanding, overdue and cancelled status. | P0 |
| FR-040 | Provide a collection dashboard showing cycles, active amounts, completion rate and access to historical cancellations. | P0 |
| FR-041 | Provide consolidated payment history and filtering across cycles. | P1 |
| FR-042 | Allow export of collection and payment records. | P1 |

### 6.8 Duplicate prevention and payment corrections

| ID | Requirement | Priority |
|---|---|---|
| FR-043 | Preserve finalized simulated outcomes, including timeout failures, on repeated, late or conflicting result delivery. Trace each such result without creating another successful record or changing terminal status. | P0 |
| FR-044 | Ensure that concurrent simulated payment processing, manual payment confirmation and cancellation preserve at most one active successful payment per obligation and mutual exclusion between paid and cancelled states. | P0 |
| FR-045 | Treat optional external UPI references as opaque identifiers. Trim surrounding whitespace and compare remaining characters exactly. Prevent any nonblank normalized reference from being associated with multiple active successful records within a collector account; permit reuse after valid reversal and preserve history. | P0 |
| FR-046 | Allow collectors to reverse an incorrectly recorded manual payment with a mandatory reason and subsequently record the payment against the correct eligible obligation. | P0 |
| FR-047 | Preserve original payment records and correction history, including actor, timestamp and reason. Corrections apply to manual payments. | P0 |
| FR-048 | Recalculate the affected obligation status, active amounts and completion rate after a manual payment reversal. | P0 |
| FR-049 | Provide advanced reconciliation for cross-cycle discrepancies. | P2 |

### 6.9 Outstanding dues and reminders

| ID | Requirement | Priority |
|---|---|---|
| FR-050 | Allow collectors to prepare an individual reminder for an outstanding or overdue obligation. | P0 |
| FR-051 | Include collection purpose, amount due, due date and a currently valid individual payment link in reminder content. | P0 |
| FR-052 | Recheck the current payment, cancellation and link-validity status before copying a reminder. Block copying when the obligation is paid or cancelled or the link is invalid. | P0 |
| FR-053 | Allow collectors to review and copy individual reminders for manual sharing. | P0 |
| FR-054 | Support preparing reminders for multiple unpaid participants in one workflow. | P1 |
| FR-055 | Maintain a history of reminder preparation or sharing actions performed through Anvaya, distinguishing these actions from confirmed delivery. | P1 |
| FR-056 | Support automatic and scheduled reminder delivery. | P2 |
| FR-061 | Provide one-click WhatsApp sharing of an individual reminder after the same eligibility and link checks. | P1 |

Anvaya can recheck status when a collector copies or initiates sharing of a reminder. It cannot prevent a collector from later sending previously copied content or confirm external delivery through manual copying.

## 7. Non-functional requirements

Quantitative thresholds are proposed MVP evaluation targets.

| ID | Category | Requirement | Priority |
|---|---|---|---|
| NFR-001 | Security | Prevent unauthorized access to collector accounts and records. | P0 |
| NFR-002 | Access isolation | Restrict every collector to their own participants, groups, cycles, obligations, attempts, payment records and link-management actions. | P0 |
| NFR-003 | Link privacy | Use unguessable links scoped to one obligation; invalid, revoked and manipulated links reveal no obligation information. | P0 |
| NFR-004 | Credential protection | Protect stored credentials and authenticated sessions. | P0 |
| NFR-005 | Collect and expose only necessary personal information. Payer views show an abbreviated participant name or appropriate short label and never show participant contact details or other participants' records. | P0 |
| NFR-006 | Preserve consistent attempts, timeout deadlines, successful payments, cancellations, reversals, reference uniqueness, obligation status and totals across failures, retries, duplicate or late asynchronous deliveries and concurrent operations. | P0 |
| NFR-007 | Auditability | Preserve traceable payment, correction, cancellation and result-processing history, including relevant identities, timestamps and reasons. | P0 |
| NFR-008 | Performance | Complete at least 95% of common interactive operations within two seconds under the proposed workload; asynchronous simulation completion is evaluated separately from interactive response time. | P0 |
| NFR-009 | Usability | Provide clear feedback for pending outcomes, successful and failed actions, invalid links and rejected operations. | P0 |
| NFR-010 | Responsiveness | Support core collector and payer workflows on desktop and mobile browsers. | P0 |
| NFR-011 | Accessibility | Support keyboard navigation, readable text, labeled inputs and status indicators understandable without color alone. | P0 |
| NFR-012 | Persistence | Preserve issued obligations, attempt initiation times, deadlines and outcomes, active payments, cancellations, corrections and totals across sessions and service restarts. | P0 |
| NFR-013 | Recoverability | Support collection-data recovery from backup following a data-loss incident. | P1 |

## 8. End-to-end user journeys

### UJ-001 — Collector onboarding and first collection

1. Register and sign in as a collector.
2. Create participants and a named group.
3. Configure a draft collection with a title, uniform amount, due date and selected participants.
4. Review the roster and expected amount, edit the draft if needed, then activate it.
5. Anvaya issues one obligation per selected participant and makes individual links available.
6. The collector copies and shares the links.

**Outcome:** A collection with immutable issued amounts and participant associations.

### UJ-002 — Successful simulated online payment

1. The payer opens a valid private link without registration and reviews the request.
2. The payer initiates a full simulated payment. Anvaya records a pending attempt and presents its status.
3. A successful simulated result is received asynchronously.
4. Anvaya verifies that the attempt remains pending within its five-minute window and the obligation can still be fulfilled, then accepts the result once, creating a successful payment record.
5. The obligation becomes paid and collection totals update. The payer can view confirmation through a valid link.

**Outcome:** One automatically reconciled payment for the correct participant and cycle, including when the browser is closed before result delivery.

### UJ-003 — Failed, pending or interrupted payment and retry

1. The payer initiates an attempt and sees pending status.
2. The browser closes or loses connection. The recorded attempt retains its actual outcome.
3. A result may arrive while the browser is closed. If unresolved five minutes after initiation, the attempt fails with a timeout reason.
4. Reopening the valid link displays the current obligation and recorded attempt outcome. Repeated initiation while pending returns the existing attempt with its original deadline.
5. If failed, including timeout, and still payable, the payer initiates a new attempt. After accepted success, further payment is blocked.
6. Duplicate or conflicting results, including late success after timeout or retry, remain traceable and leave the finalized outcome and totals unchanged.

**Outcome:** Reliable recovery and retry without duplicate successful payments.

### UJ-004 — Manual cash or external UPI payment

1. The collector receives payment outside Anvaya.
2. The collector selects the correct cycle and unpaid obligation, payment method, date and optional reference.
3. Anvaya validates the full amount, obligation eligibility and supplied UPI reference.
4. The collector confirms. Anvaya records the payment and updates the obligation and totals.

**Outcome:** A manually confirmed external payment in the same dues view as simulated payments.

### UJ-005 — Manual payment correction

1. The collector identifies a manual payment attributed to the wrong participant.
2. The collector selects the record, enters a reason and confirms reversal.
3. Anvaya preserves the original record and correction details and restores the obligation to outstanding or overdue according to the current IST date.
4. The collector re-records the payment against the correct eligible obligation. The same external UPI reference may be used after reversal.
5. Anvaya updates both collection views and history.

**Outcome:** Corrected payment attribution with preserved history and a single active successful reference association.

### UJ-006 — Outstanding or overdue payment reminder

1. The collector filters unpaid obligations and selects one.
2. Anvaya prepares an individual message with a valid link, amount, purpose and due date.
3. The collector reviews the content. Anvaya rechecks eligibility and link validity at copying.
4. The collector copies and shares the message externally.

**Outcome:** A reminder prepared from current records. A previously copied message may subsequently be sent externally even after payment or cancellation.

### UJ-007 — Repeat collection cycle

1. The collector selects an existing group using its current membership.
2. The collector configures the new collection title (which may communicate the period), uniform amount and due date, reviews and activates the draft.
3. Anvaya issues new obligations. Earlier-cycle obligations and payments retain their independent status and history, including overdue dues eligible for late payment.

**Outcome:** Repeat setup with reduced data entry and independent historical cycles.

### UJ-008 — Cancel an unpaid obligation

1. The collector identifies an issued unpaid obligation and opens cancellation.
2. The collector enters a mandatory reason and confirms.
3. Anvaya verifies the obligation has no active successful payment and cancels it. Cancellation remains available while a simulated attempt is pending; a later success result cannot fulfill the cancelled obligation.
4. Active amounts and completion rate update. The obligation and cancellation details remain in history. Cancellation is irreversible; a mistaken cancellation requires a new collection or obligation issued through a new cycle.
5. Valid links show the cancelled status and disallow payment; reminders are blocked.

**Outcome:** A traceable cancellation without collection or payment inconsistencies.

### UJ-009 — Revoke and regenerate a payment link

1. The collector identifies a misdirected or compromised link.
2. The collector revokes it or regenerates a replacement for the eligible obligation.
3. The previous link becomes invalid and exposes no obligation information; a replacement can be shared with the intended payer.
4. Obligation status, payment history and eligibility remain intact. An already initiated attempt remains subject to its original deadline, result processing and obligation eligibility rules.

**Outcome:** Access to an individual request is controlled independently of its obligation lifecycle.

## 9. Business rules

### 9.1 Collection and obligation rules

| ID | Rule |
|---|---|
| BR-001 | Each selected participant has exactly one obligation per activated collection cycle. |
| BR-002 | Participants may have independent obligations across multiple cycles. |
| BR-003 | MVP obligations use the uniform positive full-payment amount configured in the draft. |
| BR-004 | Each issued obligation has a due date inherited from its cycle. |
| BR-005 | MVP obligations require full payment. |
| BR-006 | Draft collections are editable before activation. After activation, title, amount, due date and participant and cycle associations are immutable. All obligations in a cycle share its due date. Past due dates are permitted at activation and unpaid obligations are immediately overdue. The title may communicate the period; separate period or recurrence fields are unnecessary. Group updates apply to future cycles. |
| BR-007 | Repeat cycles are collector-initiated and create independent obligations using the current reusable roster. |
| BR-008 | Earlier unpaid obligations remain in their original cycles and permit late payment; balances do not carry forward automatically. |
| BR-009 | INR is the proposed single MVP currency. |
| BR-023 | An issued obligation can be cancelled only while unpaid, including while a simulated attempt is pending. Cancellation requires a reason, actor and timestamp and is irreversible. A mistaken cancellation requires a new collection or obligation issued through a new cycle. |
| BR-024 | Cancelled obligations remain in history, are excluded from active calculations and cannot be paid or reminded. |

```mermaid
stateDiagram-v2
    [*] --> Draft: Create collection
    Draft --> Draft: Review and edit
    Draft --> Activated: Activate and issue obligations
```

Activation freezes the title, amount, due date and participant associations. An activated collection retains its history even when every obligation has been paid or cancelled. Completion is derived from active obligations rather than an additional collection lifecycle state.

### 9.2 Obligation status rules

| State | Condition |
|---|---|
| Outstanding | Issued, uncancelled and unpaid; the current IST date is on or before the due date. |
| Overdue | Issued, uncancelled and unpaid; the current IST date is after the due date. |
| Paid | Issued, uncancelled and fulfilled by one active successful payment. |
| Cancelled | Cancellation was accepted while unpaid; irreversible. |

An unpaid, uncancelled obligation remains outstanding or overdue during a pending attempt and following a failed attempt; a manual payment or cancellation may independently change the obligation status. An unpaid obligation with due date 18 December becomes overdue at the start of 19 December IST. A reversal after the deadline restores overdue status; a reversal on or before the due date restores outstanding status.

```mermaid
stateDiagram-v2
    [*] --> Outstanding: Issue on or before due date
    [*] --> Overdue: Issue after due date
    Outstanding --> Overdue: Next IST calendar day after due date
    Outstanding --> Paid: Accept full payment
    Overdue --> Paid: Accept full late payment
    Paid --> Outstanding: Reverse manual payment by due date
    Paid --> Overdue: Reverse manual payment after due date
    Outstanding --> Cancelled: Cancel unpaid with reason
    Overdue --> Cancelled: Cancel unpaid with reason
```

### 9.3 Payment attempts, payment records and concurrency

| ID | Rule |
|---|---|
| BR-010 | Each simulated attempt and each successful payment record belongs to one obligation. |
| BR-011 | An accepted payment equals the full issued obligation amount. |
| BR-012 | At most one active successful payment may fulfill an obligation across simulated and manual channels. |
| BR-013 | Pending and failed attempts create no successful payment record and contribute zero to collected amounts. Browser interruption alone does not finalize an attempt. An unresolved simulated attempt fails with a timeout reason five minutes after initiation. |
| BR-014 | Repeated delivery of the same result for an attempt must produce the same recorded outcome and at most one successful payment record. |
| BR-015 | A manual payment requires explicit collector confirmation and is separate from the simulated attempt lifecycle. |
| BR-016 | A payment record identifies its actual channel: simulated online, manual cash or manual external UPI. |
| BR-017 | Corrections apply to manual payments through auditable reversal, preserving original records. |
| BR-018 | Reversed manual payments contribute zero to collected amounts and release their active external reference association. |
| BR-025 | Simulated results may arrive asynchronously and be delivered more than once. Pending attempts become successful only if accepted before the five-minute deadline against an eligible obligation; failed attempts remain visible. Repeated initiation while pending returns the existing attempt and preserves its deadline. |
| BR-026 | Simulated and manual payments and cancellation are mutually consistent. The first accepted operation that fulfills or cancels an eligible obligation determines its state; conflicting operations cannot create an active successful payment or cancel a paid obligation. |
| BR-027 | An external UPI reference is optional. Trim surrounding whitespace and compare the remaining characters exactly as an opaque identifier; a blank normalized value is absent. If provided, it may be associated with at most one active successful record per collector account across cycles. Valid reversal releases it for legitimate reuse while preserving history. |
| BR-028 | Each accepted simulated payment has a unique payment reference and recorded timestamp; timestamps need not be unique. |
| BR-029 | Reopening a valid link displays the actual current obligation and recorded attempt outcome. A browser interruption cannot overwrite a recorded outcome. |
| BR-030 | Once an attempt has a terminal outcome, duplicate or conflicting deliveries preserve that outcome and are traceable. A success result rejected due to prior payment or cancellation is recorded as a failed attempt with the rejection reason; it creates no successful payment. An unresolved attempt fails at five minutes; later success or failure is traced against that terminal attempt and cannot fulfill any obligation or change a retry outcome. |

#### Simulated payment attempt transitions

```mermaid
stateDiagram-v2
    [*] --> Pending: Initiate simulated attempt
    Pending --> Pending: Await result, repeated initiation or browser interruption
    Pending --> Successful: Accept eligible success before deadline
    Pending --> Failed: Receive failure or reject conflicting success
    Pending --> Failed: Five-minute timeout unresolved
    Successful --> Successful: Trace duplicate or conflicting delivery, preserve outcome
    Failed --> Failed: Trace duplicate or conflicting delivery, preserve outcome
```

Retry after terminal failure creates a new attempt while the obligation is still eligible. Repeated initiation while pending returns the existing attempt with its original deadline. The five-minute timeout applies only to simulated attempts. If a still-pending attempt receives success before its deadline after another payment or cancellation has been accepted, record the rejection without changing the obligation or active totals.

#### Successful payment record transitions

```mermaid
stateDiagram-v2
    [*] --> Active: Accept simulated success or manual confirmation
    Active --> Reversed: Reverse manual record with reason
```

An active simulated payment remains active for this MVP. Original records are preserved through valid manual reversal. A correction affects the obligation and totals but preserves the identity of the reversed record.

### 9.4 Payment link and reminder rules

| ID | Rule |
|---|---|
| BR-019 | Only outstanding and overdue obligations are eligible for reminder copying or initiating sharing. |
| BR-020 | Valid links expose only the minimum individual payment-request information, including an abbreviated participant name or appropriate short label and no participant contact details. Invalid or revoked links expose no obligation information; payer registration is unnecessary. |
| BR-021 | Collectors may access only their own records and history. |
| BR-022 | A valid link shows current obligation and applicable recorded outcome, including paid or cancelled status without enabling payment. |
| BR-031 | Revocation immediately invalidates the link. Regeneration issues a replacement and invalidates the old link without changing the obligation or payment history. |
| BR-032 | Recheck unpaid, uncancelled status and current link validity at reminder copy or sharing initiation. Anvaya cannot prevent later external sending of previously copied content. |
| BR-033 | Revocation immediately prevents access and new initiation via that link. An already initiated attempt remains subject to its original timeout, normal result processing and obligation eligibility rules. |

### 9.5 Collection totals and completion rate

Active collection calculations include issued obligations that have not been cancelled. Draft previews are separate from issued amounts.

| Measure | Calculation |
|---|---|
| Active expected amount | Sum of issued amounts for all uncancelled obligations, including paid obligations. |
| Collected amount | Sum of active successful payment records for those obligations. |
| Outstanding amount | Sum of unpaid, uncancelled obligations (outstanding and overdue combined); equivalently, active expected minus collected. |
| Overdue amount | Sum of unpaid, uncancelled obligations whose due dates have passed in IST. |
| Cancelled amount (historical) | Sum of cancelled obligation amounts, shown independently of active expected and outstanding amounts. |
| Collection completion rate | Collected divided by active expected, multiplied by 100, when active expected is positive. |

When active expected is zero, collected, outstanding and overdue are zero and completion rate is displayed as **N/A — No active obligations**. This display policy avoids division by zero and distinguishes an entirely cancelled collection from an entirely paid collection. A collection with active obligations all paid has a completion rate of 100%, even if other obligations were cancelled. Drafts display projected totals and have no payment completion rate.

| Scenario (20 obligations at ₹1,000 each) | Active expected | Collected | Outstanding | Overdue | Cancelled amount | Completion |
|---|---:|---:|---:|---:|---:|---:|
| 15 paid, 5 overdue after the shared due date | ₹20,000 | ₹15,000 | ₹5,000 | ₹5,000 | ₹0 | 75% |
| Cancel one overdue obligation | ₹19,000 | ₹15,000 | ₹4,000 | ₹4,000 | ₹1,000 | 78.95% |
| Cancel all five unpaid obligations in original example | ₹15,000 | ₹15,000 | ₹0 | ₹0 | ₹5,000 | 100% |
| All 20 cancelled while unpaid | ₹0 | ₹0 | ₹0 | ₹0 | ₹20,000 | N/A |

All scenarios in this example are evaluated after the cycle's shared due date. All unpaid, uncancelled obligations in that cycle are overdue at that point. On or before the due date, its unpaid, uncancelled obligations are all outstanding and overdue amount is zero.

The example's 15 paid obligations may comprise eight simulated online payments, four manually recorded cash payments and three manually recorded UPI payments. Pending or failed attempts and reversed records have no collected value. A cancellation cannot remove a paid obligation or its active payment from totals.

## 10. Edge cases and exception scenarios

| ID | Scenario | Expected behavior |
|---|---|---|
| EC-001 | Payer repeatedly clicks payment. | Repeated or concurrent initiation while pending returns the same attempt and original deadline; at most one active successful payment fulfills the obligation. |
| EC-002 | Successful simulated result is delivered twice or concurrently. | One successful record; unchanged finalized attempt outcome and totals. |
| EC-003 | A timed-out attempt and its retry receive success results concurrently. | Trace the late result without changing the timed-out attempt. Accept the retry only while pending, within its deadline and eligible; at most one successful record exists. |
| EC-004 | Simulated success races with manual cash/UPI confirmation. | First accepted fulfillment wins; duplicate fulfillment is rejected. |
| EC-005 | Simulation reports failure. | Attempt becomes failed; obligation remains unpaid and eligible for retry. |
| EC-006 | Browser closes while payment is pending. | Preserve pending status until result or five-minute timeout; recover the recorded outcome when reopening a valid link. |
| EC-007 | Accepted success occurs before confirmation can display. | Reopening a valid link shows paid status and recorded success. |
| EC-008 | Collector submits an incorrect amount. | Reject and display required full amount. |
| EC-009 | Collector supplies the same external UPI reference for another active successful payment. | Reject within that collector account, regardless of cycle. |
| EC-010 | Manual payment attributed to wrong participant. | Allow auditable reversal and re-recording against correct eligible obligation. |
| EC-011 | Manual payment is reversed after due date. | Restore overdue status and recalculate totals using IST. |
| EC-012 | Participant removed from group after paying. | Preserve historical obligation and payment. |
| EC-013 | Participant joins after activation. | Current group changes apply to a later cycle; preserve issued associations. |
| EC-014 | Already-paid link opened. | Show paid status; prevent payment. |
| EC-015 | Invalid or revoked link opened. | Show generic error without revealing any obligation information. |
| EC-016 | Collector attempts another collector's record or link-management action. | Deny access; preserve original data. |
| EC-017 | Empty participant selection. | Prevent activation and explain missing roster. |
| EC-018 | Collector activates same draft twice or concurrently. | Issue obligations exactly once. |
| EC-019 | Obligation becomes paid during reminder preparation. | Block copying at the final eligibility check. |
| EC-020 | Processing fails partway through recording a payment or cancellation. | Preserve a consistent attempt, payment, obligation, audit history and totals; retry safely. |
| EC-021 | Collector changes amount after activation. | Reject the modification; draft editing is permitted before activation. |
| EC-022 | Collector receives a second external payment for a paid obligation. | Reject duplicate fulfillment; collector resolves the external transfer outside Anvaya. |
| EC-023 | Prior cycle remains unpaid when next begins. | Preserve both independent obligations. |
| EC-024 | Payment result arrives after unpaid obligation is cancelled. | Record rejection of fulfillment; preserve cancellation and excluded totals. |
| EC-025 | Cancellation races with a manual or successful simulated payment. | If payment wins, reject cancellation; if cancellation wins, reject fulfillment. |
| EC-026 | Cancellation reason is absent or collector attempts to cancel a paid obligation. | Reject without altering payment or totals. |
| EC-027 | All obligations are cancelled while unpaid. | All active amounts equal zero; display completion rate N/A and retain cancellation history. |
| EC-028 | All remaining active obligations are paid. | Display 100% completion when active expected is positive. |
| EC-029 | Reuse a correctly reversed external UPI reference for the right obligation. | Permit if no other active successful record within the collector account uses it; preserve reversal history. |
| EC-030 | Two manual payments concurrently use the same external UPI reference. | Accept at most one active reference association in that collector account. |
| EC-031 | Same normalized UPI reference supplied by different collector accounts. | Validate within each account without disclosing the other account's data. |
| EC-032 | Collector regenerates a link. | Old link reveals no information; replacement resolves to the same obligation. |
| EC-033 | Cancelled obligation's valid link opened. | Show cancelled status and block payment; suppress reminder copying. |
| EC-034 | A copied reminder is sent externally after payment or cancellation. | Anvaya cannot control the external send; valid link displays current status and disallows payment. |
| EC-035 | Simulation delivers a conflicting result after an attempt is finalized. | Preserve finalized outcome and record the conflict for traceability, including after timeout or a successful retry. |
| EC-036 | Due date ends while an attempt is pending. | Unpaid obligation becomes overdue from the following IST day; accepted late payment can fulfill it. |
| EC-037 | A valid link is revoked while a payment attempt is pending. | Old link exposes no information; process the existing attempt under BR-033, including its original five-minute deadline. Block new initiation through the old link. |
| EC-038 | Collector prepares a reminder containing a revoked link. | Block copying and require a currently valid link before copying. |
| EC-039 | Multiple successful simulated payments are recorded at the same timestamp. | Distinct payment references identify the separate records; timestamps may coincide. |
| EC-040 | No result arrives within five minutes. | Attempt fails with timeout reason; no successful record is created. Retry is permitted if the obligation is eligible. |
| EC-041 | A success arrives after timeout, including after a retry succeeds. | Preserve original timeout failure, trace the late result and create no additional successful record. |
| EC-042 | Result processing races with the five-minute deadline. | Success can be accepted only before the deadline while pending and eligible; an unresolved attempt at the deadline fails with timeout reason. Preserve the terminal outcome and consistent totals. |
| EC-043 | Mistaken cancellation. | Preserve irreversible cancellation and audit history; issue a new obligation through a new cycle if needed. |
| EC-044 | Cycle is activated with a past due date. | All issued unpaid obligations are immediately overdue. |
| EC-045 | UPI references differ only in surrounding whitespace or character case. | Trim whitespace; match remaining characters exactly. Blank is absent; case differences remain distinct. |

## 11. Dependencies and assumptions

### Product dependencies

- Approved discovery and the product decision log in Section 15.
- Collectors have required participant information and can share links externally.
- Collectors independently verify payments received outside Anvaya and enter accurate records.
- Simulation can demonstrate controlled pending, success and failure outcomes, asynchronous receipt, repeated delivery and concurrent operation scenarios without moving funds.
- Approved product rules and resolved policy details in Section 15.

### Assumptions

| ID | Assumption |
|---|---|
| A-001 | Each collector independently manages their own collection records. |
| A-002 | Uniform full-payment amounts are sufficient for the initial target workflows. |
| A-003 | Reusable participant groups are common enough to save setup effort. |
| A-004 | Payers can access individual requests through a web browser. |
| A-005 | Payers may differ from the participant associated with the obligation. |
| A-006 | Collectors verify external payments using their existing records or payment applications. Optional references cannot establish uniqueness of distinct external transfers by themselves. |
| A-007 | INR is sufficient for the initial audience; overdue calculations use IST. |
| A-008 | Demonstrations and user validation use fictional or redacted data. |

User behavior, pain severity, willingness to switch and payment-link trust remain unvalidated.

## 12. Success metrics

The following values are proposed evaluation targets rather than measured results.

| ID | Metric | Target |
|---|---|---|
| SM-001 | First collection setup with 20 new participants | Within 10 minutes |
| SM-002 | Repeat setup with an existing group | Within 1 minute |
| SM-003 | Manual payment recording time | Within 30 seconds |
| SM-004 | Reconciliation and unpaid-participant identification | At least 30% faster than existing workflow |
| SM-005 | Duplicate successful payment records in tested race, retry and delivery scenarios | Zero |
| SM-006 | Correct obligation states and collection totals including cancellations and reversals in tested scenarios | 100% |
| SM-007 | Reminder copy actions accepted for paid or cancelled obligations in testing | Zero |
| SM-008 | Payers identifying sender, purpose, amount and cycle correctly | At least 90% |
| SM-009 | Participants in usability evaluation completing core collector tasks without assistance | At least 90% |
| SM-010 | Pilot collectors willing to use Anvaya for a subsequent cycle | At least 70% |

Evaluate using fictional data with independent tutors and at least one recurring collector outside education. Compare task times, reconciliation accuracy, duplicate entries and reminder eligibility against existing workflows. Where feasible, benchmark against the direct competitors identified in discovery. Simulation can demonstrate collection and payment-processing behavior; actual payment reliability, settlement and behavior under real-money conditions remain outside these metrics. SM-007 measures Anvaya's copy actions, since external delivery of previously copied messages cannot be controlled.

## 13. MVP prioritization

### P0 — Essential MVP

- Collector registration and authentication; participant and group management.
- Editable collection drafts, activated immutable individual obligations with uniform amounts, one-time and collector-initiated repeat cycles.
- Private individual payment links with revocation and regeneration, guest payer access and minimal disclosure.
- Pending, successful and failed simulated attempts; asynchronous results, five-minute timeout, repeated-initiation deduplication, recovery and duplicate or late-result handling.
- Manual cash and external UPI recording; optional UPI reference uniqueness within a collector account.
- Correct concurrent fulfillment and cancellation; auditable manual payment reversal and unpaid obligation cancellation.
- Collection dashboard, obligation/payment history, outstanding, overdue and cancelled views, active totals and completion rate.
- Individual reminder review and copying with latest eligibility checks.
- Essential security, privacy, data integrity, usability, performance and persistence controls.

### P1 — Post-core improvements

- Account recovery, bulk participant import, search and filtering.
- Participant-specific amounts before activation.
- Consolidated payment history filters and collection exports.
- Bulk reminder preparation, reminder action history and one-click WhatsApp sharing.
- Backup recovery capability.

### P2 — Future enhancements

- Automatic recurring cycle creation and configurable payment-link expiry.
- Payment evidence attachments and advanced reconciliation.
- Automated and scheduled reminders.
- Partial payments, discounts and accounting extensions subject to further discovery and scope approval.

### Product dependency sequence

```mermaid
flowchart TD
    A[Collector authentication] --> B[Participants and groups]
    B --> C[Drafts and issued obligations]
    C --> D[Private payment links]
    D --> E[Simulated attempts and asynchronous results]
    C --> F[Manual payment recording]
    C --> G[Unpaid obligation cancellation]
    E --> H[Duplicate prevention and integrity]
    F --> H
    G --> H
    H --> I[Manual corrections and reconciliation]
    I --> J[Dashboard and payment history]
    J --> K[Individual reminders]
    K --> L[End-to-end validation]
```

## 14. Acceptance criteria

Every P0 requirement has a corresponding criterion. Tests use fictional or redacted data and the approved product rules. The resolved policies in Section 15 apply throughout.

### 14.1 Authentication and participant management

| Requirement | Acceptance criterion |
|---|---|
| FR-001 | Valid registration creates a collector account; duplicate registration for the same email is rejected. |
| FR-002 | Valid credentials permit sign-in, invalid credentials are rejected, and sign-out ends authenticated access. |
| FR-003 | An unauthenticated request to collector functionality is denied. |
| FR-005 | A collector can create, view and update a named participant with optional contact details; a missing name is rejected. |
| FR-006 | A collector can create a named group and add or remove participants without duplicate membership. |
| FR-007 | The same group can initiate two independent cycles without recreating participants. |
| FR-008 | Removing a participant from an active group preserves existing obligations, attempts and payment history. |

### 14.2 Collection cycles and payment links

| Requirement | Acceptance criterion |
|---|---|
| FR-011 | A collector creates a one-time draft with a valid title, group, positive uniform amount and due date; activation rejects an empty selection or missing/invalid required values. |
| FR-012 | After changing existing group membership, a collector creates a new cycle using the current roster; earlier cycles remain unchanged. |
| FR-013 | Activating a draft with ten selected participants issues exactly ten obligations at the same configured amount. Repeated or concurrent activation creates no duplicates. |
| FR-014 | After activation, attempts to change the title, amount, participant or cycle associations, or due date are rejected, including after changes to the source group. |
| FR-015 | Before activation, the collector can review participant selection, count, configured amount, due date and calculated expected total. |
| FR-057 | The collector can revise draft title, selected participants, amount and due date; updated values appear in preview and are used on activation. A draft has no payable links or issued obligations. |
| FR-058 | An unpaid obligation can be irrevocably cancelled only with a reason. Actor, timestamp and reason persist; paid obligations cannot be cancelled. A cancelled obligation cannot be restored, paid or reminded and remains historically visible outside active totals. A new cycle can issue a new obligation without altering the cancelled record. |
| FR-018 | Each issued obligation has a private unguessable link that opens only its individual request without requiring registration. |
| FR-019 | A valid link displays the necessary collector identity, collection title, abbreviated participant name or appropriate short label, amount, due date, obligation status and applicable attempt outcome. Participant contact details and unrelated records are absent; no separate collection-period field is required. |
| FR-020 | Valid links expose only their associated request; invalid, revoked or manipulated links expose no obligation information. |
| FR-021 | Initiating or processing payment against a paid or cancelled obligation creates no further active successful record. |
| FR-022 | Revocation immediately blocks access and new initiation through the old link. Regeneration for an unpaid obligation produces a distinct valid link for the same obligation and preserves history. An existing pending attempt may still succeed before its timeout if eligible; the replacement link displays the recorded outcome. |

### 14.3 Simulated and manual payments

| Requirement | Acceptance criterion |
|---|---|
| FR-024 | A valid link for an outstanding or overdue obligation initiates one full simulated attempt. Repeated and concurrent initiation while pending returns the same attempt identity, with its original initiation time and deadline unchanged. |
| FR-025 | Initiate at time T and verify an unresolved attempt remains pending before T + five minutes, including after browser closure. At T + five minutes it is failed with a timeout reason and creates no successful payment record. Success or failure accepted before the deadline remains terminal after the deadline. |
| FR-026 | An asynchronously received success accepted before the five-minute deadline creates one successful payment record, marks the obligation paid and updates collected totals. |
| FR-027 | Reopen a valid link before the deadline and verify pending status; reopen after the five-minute deadline and verify failed status and timeout reason. Retry while unpaid and uncancelled creates a distinct attempt. A successful retry creates exactly one active successful payment record; paid or cancelled obligations cannot be retried. |
| FR-028 | Distinct accepted simulated payments have distinct references and recorded timestamps. Two payments with the same timestamp still have distinct references. |
| FR-059 | Close the browser before an asynchronous result arrives within five minutes. Deliver success twice and reopen a valid link; exactly one successful record exists and paid status is displayed. Repeat with failure and verify the obligation remains payable. |
| FR-060 | For pending, failed and accepted-success attempts, history identifies each attempt, initiation timestamp, deadline, outcome and its obligation. Only accepted success creates a payment record. Repeated or rejected results are traceable to their attempt. |
| FR-029 | Collector confirms a full externally received payment against an explicitly selected unpaid, uncancelled obligation, creating one active manual payment. |
| FR-030 | Cash and external UPI are individually selectable manual methods. |
| FR-031 | A manual record retains amount, payment date, method, optional supplied reference, recording collector and recorded timestamp; recording without a UPI reference is permitted. |
| FR-032 | Underpayment, overpayment and submission against a paid or cancelled obligation are rejected without changing records or totals. |
| FR-033 | History distinctly identifies simulated online, manual cash and manual external UPI records. |

### 14.4 Payment tracking and reconciliation

| Requirement | Acceptance criterion |
|---|---|
| FR-035 | An obligation displays outstanding, overdue, paid or cancelled as determined by its own state; pending and failed attempt status is separately visible and does not imply payment. |
| FR-036 | Ten obligations of ₹500 with six paid and four unpaid yield expected ₹5,000, collected ₹3,000 and outstanding ₹2,000. After the shared due date, overdue is ₹2,000. Cancelling one unpaid obligation yields expected ₹4,500, collected ₹3,000, outstanding and overdue ₹1,500, and cancelled ₹500. Cancelling all remaining unpaid obligations yields 100% when active expected is positive. An entirely cancelled collection has zero active amounts, separately displayed cancelled amount and N/A completion. |
| FR-037 | An unpaid obligation remains outstanding throughout its due date in IST, becomes overdue at the start of the following IST day and permits late payment. Activating a cycle with a past due date issues all its unpaid obligations as overdue immediately. |
| FR-038 | Collector can view linked attempt outcomes, successful payment records, channel, amount, date, reference, reversals and cancellations with their applicable history. |
| FR-039 | Each obligation status filter returns only records satisfying that status; the outstanding amount includes both Outstanding and Overdue obligations while the Outstanding status filter excludes Overdue. |
| FR-040 | Dashboard values reconcile with underlying active obligation and payment records, show completion rate or N/A appropriately and provide access to historical cancellations. |

### 14.5 Duplicate prevention, concurrency and correction

| Requirement | Acceptance criterion |
|---|---|
| FR-043 | Deliver duplicates of a successful result and verify exactly one successful record. Following timeout, deliver a late success before and after a successful retry; the original attempt remains failed with timeout reason and no payment record, the retry remains successful, and totals reflect only the retry. Deliver failure after success and verify the original outcome and totals remain unchanged; deliveries are traceable. |
| FR-044 | Concurrent simulated/manual success, concurrent success deliveries for one attempt or a timed-out attempt and its retry, and payment/cancellation races each produce one consistent winning outcome. A paid obligation has one active payment and no cancellation; a cancelled one has no active payment. Rejected fulfillment or cancellation cannot alter totals. |
| FR-045 | Within one collector account, references `ABC123` and ` ABC123 ` conflict across cycles and concurrent submissions; `abc123` is distinct. A blank or whitespace-only reference is treated as absent. After valid reversal, the normalized reference may be reused against the correct eligible obligation, with both records traceable. The same reference in another account does not affect or disclose the first account. |
| FR-046 | An incorrect manual record can be reversed only with a reason; a simulated record cannot be manually reversed. A second reversal of the same record is rejected. |
| FR-047 | Original manual record details and reversal actor, timestamp and reason remain visible after correction and subsequent re-recording. |
| FR-048 | Reversing an active ₹500 manual payment reduces collected by ₹500, increases outstanding by ₹500, updates completion rate and returns the obligation to outstanding or overdue using the current IST date. |

### 14.6 Reminders

| Requirement | Acceptance criterion |
|---|---|
| FR-050 | Individual reminders can be prepared for outstanding and overdue obligations; paid and cancelled obligations are ineligible. |
| FR-051 | Reminder content contains purpose, full amount due, due date and a currently valid link for the selected obligation. |
| FR-052 | If an obligation is paid or cancelled, or its link is revoked, after preparation but before copying, the final check blocks copying. A reminder prepared with a revoked link must use a valid replacement before being copied. |
| FR-053 | Collector can review and copy an eligible individual reminder for external sharing; copying is represented as a copy action rather than proof of delivery. |

### 14.7 Non-functional acceptance criteria

| Requirement | Acceptance criterion |
|---|---|
| NFR-001 | Unauthenticated access to protected collector data and operations is denied. |
| NFR-002 | Two collector accounts cannot view or modify each other's participants, groups, cycles, obligations, attempts, payments, links or history. |
| NFR-003 | Payment links cannot be used to enumerate other requests; invalid, revoked or manipulated links disclose no obligation information. |
| NFR-004 | Authentication credentials are protected, sensitive credentials are absent from visible logs, and signed-out sessions cannot access protected functionality. |
| NFR-005 | Payer-facing pages expose only necessary information for one obligation, an abbreviated participant name or appropriate short label, and no participant contact details or unrelated records. |
| NFR-006 | Fault, retry and concurrency tests cover repeated initiation, timeout/result races, late results, payments, cancellation, reversal and normalized UPI references; each preserves consistent terminal states, history and totals without partial financial transitions. |
| NFR-007 | Payment records, manual reversal details, cancellation details and repeated or rejected result-processing outcomes remain traceable to their original records and applicable actors, timestamps and reasons. |
| NFR-008 | At least 95% of tested common interactive operations finish within two seconds with 100 participants, 12 cycles and five simultaneous users. Asynchronous payment outcome latency is excluded from that interactive timing measurement. |
| NFR-009 | Pending, success, failure, invalid link and rejected-action scenarios provide understandable feedback that agrees with the recorded outcome and leave consistent data. |
| NFR-010 | Core workflows function at representative mobile and desktop viewport widths. |
| NFR-011 | Core workflows support keyboard navigation, labeled controls and status indicators understandable without relying on color alone. |
| NFR-012 | Issued obligations, recorded attempt outcomes, initiation times and deadlines, payments, cancellations, reversals and totals survive sign-out, sign-in and restart. A pending attempt keeps its original deadline; after five minutes without resolution, recovery shows a failed timeout outcome, even if no browser session remained open. |

### 14.8 MVP completion criteria

- All approved P0 requirements pass their acceptance criteria.
- All nine defined journeys can be demonstrated end to end.
- Payment failure and interruption, five-minute timeout and recovery, repeated initiation, late or conflicting results, asynchronous duplicate delivery, concurrent payment/cancellation, duplicate UPI reference and auditable correction scenarios pass.
- No unresolved critical defects affect payment accuracy, data integrity or privacy.
- The product owner accepts the delivered scope.

## 15. Product decision log

### 15.1 Resolved product decisions

The product owner approved Option A for D-001 through D-007, with the following binding clarifications for the MVP.

| Decision | Approved choice | Rationale |
|---|---|---|
| D-001 — Amounts | Uniform full-payment amount per cycle; participant-specific amounts remain P1. | Simplifies repeat setup and validation for the primary recurring-fee use case. |
| D-002 — Collection lifecycle | Editable drafts. Activated amounts and participant associations are immutable. Unpaid obligations may be cancelled with a mandatory reason and audit history; cancelled obligations cannot be paid or reminded and are excluded from active expected, outstanding and overdue amounts. | Protects issued obligations and provides a traceable way to handle legitimate cancellations. |
| D-003 — Payer access | Private, unguessable, individual links without registration, minimal disclosure, P0 revocation and regeneration, and no obligation information on invalid or revoked links. | Reduces payer friction while limiting and controlling request exposure. |
| D-004 — Recurrence | Collector initiates repeat cycles using the current reusable group; automatic generation is deferred. | Delivers roster reuse with manageable MVP scope. |
| D-005 — References and corrections | Optional UPI reference; uniqueness among active successful records within one collector account. Manual payment reversal with a reason preserves history and releases the reference for correct re-recording. Simulated payments are not manually correctable. | Supports mixed-channel reconciliation without requiring every external receipt to have a reference and preserves a complete correction trail. |
| D-006 — Overdue and prior dues | Earlier-cycle obligations are independent and allow late payment. Overdue begins on the day after the due date in IST. | Preserves clear cycle attribution and an unambiguous deadline boundary. |
| D-007 — Reminders | Individual review and copy are P0; one-click WhatsApp sharing is P1; automation is deferred. Check current eligibility when copying, with no control over subsequent external sending of copied content. | Supports useful follow-up while keeping the MVP small and accurate about its delivery capabilities. |

Additional approved clarifications incorporated in FR-025 through FR-028, FR-043, FR-044, FR-059 and FR-060 distinguish obligations, attempts and accepted records; support pending, successful and failed outcomes independent of browser lifecycle; demonstrate asynchronous result receipt and duplicate delivery; preserve integrity under concurrent payments and cancellation; and require unique simulated payment references with recorded, potentially equal timestamps.

### 15.2 Resolved follow-up decisions

The product owner resolved all six follow-up items and approved the resulting policies.

| ID | Decision | Approved policy |
|---|---|---|
| R-001 | Activated cycle metadata and past due dates | Freeze title, amount, participant associations and due date after activation. Permit past due dates at activation; unpaid obligations are immediately overdue. The title may communicate the collection period without separate metadata. |
| R-002 | Pending attempt recovery and conflicting simulated results | Unresolved simulated attempts fail five minutes after initiation with a timeout reason; repeated initiation while pending returns the existing attempt and deadline. Retry after failure if eligible; browser closure alone does not cause failure. Preserve terminal outcomes and trace late, conflicting or duplicate results without another successful payment record. A success rejected due to prior payment or cancellation records a rejection reason. |
| R-003 | Cancellation recovery | Cancellation is irreversible. Preserve the cancelled obligation and its audit history. Address mistaken cancellation through a new collection or obligation issued through a new cycle. |
| R-004 | Link revocation during a pending attempt | Immediately block access and new initiation through the revoked link. Already initiated attempts remain subject to normal result processing, timeout and obligation eligibility rules; a valid replacement link shows the latest recorded outcome. |
| R-005 | Zero-active-expected completion | Display N/A for zero active expected and 100% when all remaining positive-value active obligations are paid; show historical cancelled amounts separately. |
| R-006 | Reference formatting and payer display | Normalize optional UPI references by trimming surrounding whitespace and comparing the remaining characters exactly as an opaque identifier. Display only an abbreviated participant name or appropriate short label on the payer page; never expose participant contact details. |

All seven initial decisions and six follow-up decisions are resolved. The additional correction to the illustrative calculation in Section 9.5 reflects the shared cycle due date. Product success targets remain unmeasured.

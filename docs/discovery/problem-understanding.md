# DISC-001 — Product Discovery and Problem Understanding

## Executive summary

Anvaya is a proposed collection management platform for individuals, informal collectors, and small organizations. The initial focus is independent tuition teachers and other recurring fee collectors. The same workflow should support a trip organizer, a small event, or a housing society collecting from a known roster.

The problem worth testing is the work between asking for money and knowing whom to follow up with. Collectors may need to match payments to the right person and collection cycle, account for payments received offline, and avoid reminding someone who already paid. The workflow is a reasonable scope for a solo contest MVP. Direct competitors already cover much of it, so the case for adoption depends on showing a meaningful improvement in effort or accuracy.

**Evidence status.** Product decisions describe the agreed direction. Verified public information describes capabilities documented by vendors as of 18 December 2026. Workflow descriptions, pain points, and expected adoption are hypotheses. No primary user interviews or observational studies have been conducted.

## Product vision

Give a collector one place to reuse a participant list, assign what each person owes, and see what remains outstanding. A payer receives a private request for their own obligation. The collector can check the same record whether a payment was simulated online or recorded manually after being received outside Anvaya.

## Problem statement

When one organizer collects from several people, a payment record alone may leave open who paid, what it covered, and whether a reminder is still due. The proposed job is to turn a list of expected contributions into a current, reliable list of paid and outstanding obligations with little repeated setup.

For example, a trip organizer asking 12 people for ₹500 each expects ₹6,000. The total collected helps the organizer plan, while the participant-level record tells them whom to follow up with. In a recurring collection, a payment must also be matched to the correct cycle.

## Primary and secondary target segments

- **Primary — independent tuition teachers and other recurring fee collectors.** A stable roster and regular due dates create repeated opportunities to save setup and follow-up time. Tutors are the first audience for validation. Other recurring collectors help test whether the workflow transfers across domains.
- **Secondary — group trip organizers.** A known roster and a fixed contribution make a straightforward one-time use case. Use is likely occasional, and repeated adoption may depend on who organizes the next trip.
- **Secondary — small event organizers.** A known group may need a reliable list of paid participants by a deadline. Use is likely episodic, with repeat use possible for clubs that run several events.
- **Secondary — housing society collectors.** Maintenance dues can recur monthly, making a reusable roster valuable. Prior balances, adjustments, accounting, and committee handoffs may make a lightweight workflow insufficient for some societies.

## Existing collection workflows

These are plausible workflows and workarounds to verify in interviews.

- **Recurring fees.** A tutor sends a fee request by WhatsApp, receives UPI or cash, updates a notebook or spreadsheet, and follows up individually with parents whose payment is missing from the record.
- **Group trips.** The organizer posts an amount and a UPI ID or QR code to a chat, confirms transfers from app history or messages, and tracks outstanding contributions in a chat list or spreadsheet.
- **Small events.** The organizer takes registrations through a form or chat, then cross-checks payment references or screenshots against the attendee list before confirming places.
- **Housing societies.** The collector issues dues by flat, checks bank transfers and cash entries against a ledger, and carries unresolved items into the next cycle.

## User pain points

- **Reconciliation.** A payer's name may differ from the participant's, multiple payments may have the same amount, or a payment may be attributed to the wrong cycle.
- **Stale records.** Payments and confirmations may be spread across chat, payment history, and cash notes. A missed update can leave the collector with an inaccurate dues list.
- **Follow-up.** Rechecking payment status before each reminder costs time. A reminder sent to someone who already paid can undermine trust.
- **Repeated setup.** Rebuilding a similar list every cycle takes effort and can cause omissions when participants join or leave.
- **Payer uncertainty.** A recipient may hesitate to open an unfamiliar link or be unsure which amount or cycle it refers to.

The frequency and severity of each pain point are unvalidated.

## Competitive landscape

The capabilities below are documented by the vendors. User outcomes, current adoption, and comparative usability have not been independently measured.

- **Dueday** documents repeat fee tracking, UPI links and QR codes, manual payment updates, partial payments, WhatsApp drafts, and automatic email reminders. It is a direct benchmark for recurring collections and low-effort follow-up. [Dueday tuition fee reminders](https://www.dueday.in/tuition-fee-reminder.html)
- **FeeSetu** lists monthly billing cycles, pending-fee tracking, manual cash and UPI entries, and WhatsApp reminders for tutors and other small operators. Its documented workflow already overlaps with mixed-channel payment tracking and cross-domain use. [FeeSetu plan features](https://feesetu.in/pricing)
- **Razorpay Payment Links** documents hosted payment links, dashboard status tracking, and automated email or SMS reminders. Its documentation describes a workflow organized around issued links, including batched links. Compare how much work it takes to reuse a participant list and review a whole cycle. [Razorpay payment links](https://razorpay.com/docs/payments/payment-links/how-it-works) · [Razorpay reminders](https://razorpay.com/docs/payments/payment-links/reminders)
- **Splitwise** documents group expense balances and the ability to record payments made outside the app. Its workflow is built around splitting expenses and settling balances. It is a plausible substitute for trips where the organizer and participants need to share costs. [Splitwise getting started](https://kb.splitwise.com/getting-started/how-do-i-use-splitwise)
- **Unstop** describes event listings, registration forms, and support for paid opportunities in its organizer FAQ. It is relevant when collection is part of a larger registration workflow. [Unstop organizer FAQ](https://unstop.com/faq/organizers/General)
- **Mygate** documents recurring invoices, collection reports, reminders, and cash reconciliation as part of its society accounting offering. It sets a benchmark for societies that need maintenance collections alongside accounting. [Mygate offerings](https://mygate.in/offerings/)

## Proposed differentiation

**Unvalidated hypothesis.** Starting from a reusable participant roster and tracking obligations independently of a payment provider could make collections easier to set up and reconcile across online and offline payment channels. In practice, a collector would start a cycle with a known group, see what each person owes, and review all outstanding dues before sending reminders. The workflow would remain useful when the collector records a payment received outside Anvaya.

Dueday and FeeSetu already overlap with this proposition. The question is whether the combined workflow takes less effort, produces fewer matching errors, or makes it easier to follow up accurately. Provider independence describes how collectors manage obligations. The MVP demonstrates this through simulation and manual recording.

## Core product scope and boundaries

**In scope**

- Create and reuse participant groups for one-time and repeat collection cycles.
- Assign and track a separate full-payment obligation for each participant in a cycle.
- Share a private payment link for an individual obligation and support a simulated online payment outcome.
- Manually record full payments received offline, such as cash.
- Reconcile payments by associating them with the right participant and cycle, review the payment record, and correct mistaken entries. Show paid, outstanding, and overdue obligations.
- Identify who needs a reminder from the current dues list and let the collector review and share it. Collector-initiated reminders are the proposed starting point for the solo MVP.

**Outside the initial MVP**

- Full expense splitting, including calculating or settling balances among participants.
- Partial payments, live payment processing, real-money wallets, escrow, and advanced analytics.
- Automated bank reconciliation, provider integrations for live collections, and domain-specific systems such as school administration, event ticketing, or society accounting.

## Assumptions and validation status

All of the following are **unvalidated**.

- **User behavior.** Collectors combine chat, payment history, and manual tracking, and reuse enough of the same roster for carry-forward setup to save effort.
- **Pain severity.** Reconciling payments and following up takes enough time or causes enough errors to justify changing the current process.
- **Willingness to switch.** Collectors will move the working dues list into Anvaya and keep manual entries current even when they already have a spreadsheet or fee-management tool.
- **Payment-link trust.** Payers will open a private link from a known collector and understand the amount, purpose, and collection period.
- **Scope fit.** Full-payment obligations cover enough cases to make the workflow useful, and the same concepts fit at least one secondary use case without special handling.

## Risks and constraints

- **Competition and duplicate work.** If collectors continue maintaining a separate ledger, Anvaya may add data entry. Similar existing capabilities raise the bar for switching.
- **Payment accuracy.** Duplicate records, mistaken manual entries, and ambiguous matches can create incorrect dues and reminders. A collector needs to be able to review and correct the record before following up.
- **Privacy and trust.** A misdirected or forwarded link could expose personal dues. Limit the information visible to a payer to their own request, and use fictional or redacted data in demos and research.
- **Exceptions and solo delivery.** Discounts, arrears, partial payments, reminder automation, and organization-specific reporting can expand the project quickly. Establish how often exceptions occur before extending the MVP.
- **Limits of simulation.** Simulated payments can test the collection workflow and status handling. Real-payment reliability, settlement behavior, and payer behavior when money is at stake remain open.

## Proposed user validation approach

1. **Observe recent collections.** Start with independent tutors and include at least one recurring collector outside education. Ask each to walk through their last cycle with redacted records. Record the tools used, time spent matching payments and chasing dues, and instances of duplicates, unmatched payments, or mistaken reminders.
2. **Compare the same tasks.** With fictional data, ask collectors to set up a collection, record a cash payment, reconcile a simulated online payment, identify overdue participants, and reuse the group for the next cycle. Compare time, matching errors, incorrect reminders, and duplicate data entry with their current workflow. Use Dueday or FeeSetu as a direct benchmark where feasible.
3. **Test payer comprehension and trust.** Show parents or other intended payers a sample request from a known collector. Check whether they can identify the sender, purpose, amount, and cycle, and ask what would make them hesitate to open or use it.
4. **Review the build decision.** Proceed with the proposed scope if multiple collectors describe recurring pain, the prototype shows an observable improvement on the same tasks, and collectors are willing to use it for a subsequent cycle. Revisit the scope if manual tracking is already quick, existing products solve the problem adequately, or exceptions outside the MVP dominate.

## Product decisions and their rationale

- **Lead with recurring fees.** A repeated cycle provides several opportunities to observe the same workflow and assess whether roster reuse saves work.
- **Keep the workflow domain-neutral.** Participant, obligation, cycle, and payment apply to tuition fees, trip contributions, small-event fees, and straightforward society dues.
- **Track simulated online and manually recorded offline payments together.** A single dues view can help collectors follow up consistently when payments arrive through different channels. The value of that view still needs validation.
- **Use simulated payments for the contest MVP.** This makes it practical for a solo developer to demonstrate the collection lifecycle without moving or holding customer funds.
- **Prioritize reconciliation and reminders within a full-payment workflow.** These are the tasks most directly tied to knowing whom to follow up with. Expense splitting, partial payments, and advanced reporting can be reconsidered if discovery shows they are essential.

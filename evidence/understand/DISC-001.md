# DISC-001 — Product discovery evidence

**Lifecycle stage** — Understand (product discovery and problem understanding).

## Objective and starting assumptions

Assess whether Anvaya addresses a meaningful collection problem, choose an initial audience, and define a solo-developer MVP. The initial proposal assumed that tutors, housing societies, event organizers, trip organizers, or small businesses might benefit from payment links, participant-level tracking, and reminders. Group and split collections, transaction history, and dashboards were candidate capabilities. The MVP was expected to use simulated or sandbox payments.

## Codex contributions

- Mapped possible workflows using chat, UPI, cash, notebooks, and spreadsheets. Identified payment matching, outdated payment records, and inaccurate follow-up as hypotheses.
- Compared tutors, small event organizers, and housing societies by likely usage frequency, pain, and fit for a solo MVP. Recommended independent tutors as the first validation audience because recurring fees provide repeated opportunities to observe the workflow.
- Reviewed public vendor material for Dueday, FeeSetu, Razorpay Payment Links, Splitwise, Unstop, and Mygate. Found that existing tools already document recurring fees, reminders, and mixed-channel tracking. Proposed testing roster reuse and reconciliation against those alternatives. [Competitor sources and findings](../../docs/discovery/problem-understanding.md#competitive-landscape)
- Produced the initial analysis in chat with five validation questions, then wrote the repository discovery document after the user refined the scope.

## Human review and changes

The user kept independent tutors and other recurring fee collectors as the primary audience and explicitly chose a **domain-neutral collection workflow**. Trip organizers, small events, and housing society collections became secondary use cases. The user subsequently approved the revised discovery document.

The initial recommendation centered on one tuition fee cycle. The approved direction specifies reusable participant groups, individual obligations, one-time and repeat cycles, private links, simulated online payments, manually recorded offline payments, reconciliation, and reminders. Full expense splitting, partial payments, live processing, wallets, escrow, and advanced analytics were excluded from the initial MVP. The proposed roster-first, payment-provider-independent workflow remains a hypothesis.

## Model and reasoning effort

- Initial discovery analysis and competitor research — GPT-6.2 Sol Medium.
- Revision and repository discovery document —  GPT-6.2 Sol Medium.
- Evidence documentation —  GPT-6.2 Sol Light.

Medium reasoning is appropriate for product analysis because it requires weighing segment trade-offs, interpreting competitor evidence, and deciding which assumptions matter most. Low reasoning is appropriate for evidence documentation because it summarizes completed work and checks repository status from the existing record. These are task-fit rationales. Actual settings are unrecorded.

## Deliverable and validation limits

The approved deliverable is [docs/discovery/problem-understanding.md](../../docs/discovery/problem-understanding.md). No primary interviews or observed collection trials were conducted. User behavior, pain severity, willingness to switch, payment-link trust, and the usefulness of the proposed differentiation remain unvalidated. Vendor sources establish documented capabilities. Execution metrics, interaction timestamps, session links, and screenshots are unrecorded.

## Visual evidence

- [Initial discovery prompt](screenshots/DISC-001-01-initial-prompt.png)
- [Codex discovery analysis](screenshots/DISC-001-02-discovery-analysis.png)
- [Human review and product refinement](screenshots/DISC-001-03-human-refinement.png)
- [Approved discovery deliverable](screenshots/DISC-001-04-deliverable.png)

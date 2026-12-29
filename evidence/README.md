# Anvaya lifecycle evidence

This index links actual Codex work and recorded results. Approved artifacts, implementation records, tests and reviewer-facing screenshots retain their original dates and verification boundaries. OpenAI Codex was used exclusively.

| Lifecycle | Recorded contribution and evidence |
| --- | --- |
| Understand | Defined and scoped the collector reconciliation problem, target users, alternatives and assumptions. [Discovery](understand/DISC-001.md) · [Approved DISC-001](../docs/discovery/problem-understanding.md) |
| Plan | Translated the product scope into traceable requirements, acceptance criteria, 18 implementation tasks and seven gates. [Requirements evidence](plan/REQ-001.md) · [Plan evidence](plan/PLAN-001.md) · [Approved plan](../docs/planning/implementation-plan.md) |
| Design | Designed modular monolith, PostgreSQL constraints, financial transaction protocol, owner-scoped API and security. [ARCH-001](design/ARCH-001.md) · [ARCH-002](design/ARCH-002.md) · [ARCH-003](design/ARCH-003.md) · [OpenAPI](../docs/architecture/openapi.yaml) |
| Implement | Built end-to-end feature slices with migrations, APIs, UI and tests. See the complete task index below. |
| Test | [P0 acceptance matrix](test/IMP-017-acceptance-matrix.md) · [Measured workload](test/IMP-017-workload.md) · [Read-only financial integrity checks](test/IMP-017-integrity.sql) · [Acceptance record](implement/IMP-017.md) |
| Review | [IMP-017 defect and invariant review](review/IMP-017-defect-review.md) · [G6 verification](implement/IMP-017.md) |
| Debug | [IMP-015 real worker interruption/recovery](implement/IMP-015.md) · [IMP-017 hosted CI regression and corrective local verification](implement/IMP-017.md) · [Regression review](review/IMP-017-defect-review.md#hosted-ci-regression-follow-up-2829-december-2026). Product owner reports corrected hosted CI passed. |
| Automate | [Pinned verification workflow](../.github/workflows/verify.yml) · [Dockerfile](../Dockerfile) · [Release Compose](../compose.release.yaml) · [Deterministic release smoke](../release/smoke.mjs) · [IMP-018 release evidence](implement/IMP-018.md) · [Operations](../release/README.md) |

## Implementation task records

- Foundation: [IMP-001](implement/IMP-001.md), [IMP-002](implement/IMP-002.md), [IMP-003](implement/IMP-003.md).
- Collector, participants and rosters: [IMP-004](implement/IMP-004.md), [IMP-005](implement/IMP-005.md), [IMP-006](implement/IMP-006.md).
- Collection, link and obligation workflows: [IMP-007](implement/IMP-007.md), [IMP-008](implement/IMP-008.md), [IMP-009](implement/IMP-009.md), [IMP-010](implement/IMP-010.md), [IMP-011](implement/IMP-011.md).
- Reconciliation, manual and simulation processing: [IMP-012](implement/IMP-012.md), [IMP-013](implement/IMP-013.md), [IMP-014](implement/IMP-014.md), [IMP-015](implement/IMP-015.md).
- Reminders, acceptance and release: [IMP-016](implement/IMP-016.md), [IMP-017](implement/IMP-017.md), [IMP-018](implement/IMP-018.md).

## Representative screenshots

[Application foundation](implement/screenshots/IMP-001-03-running-application.png) · [Activation review](implement/screenshots/IMP-009-01-activation-review.png) · [Guest outcome](implement/screenshots/IMP-015-03-payment-success.png) · [Reconciliation](implement/screenshots/IMP-013-04-reconciliation.png) · [Acceptance matrix](implement/screenshots/IMP-017-01-acceptance-matrix.png) · [Performance verification](implement/screenshots/IMP-017-04-performance-verification.png) · [CI evidence](implement/screenshots/IMP-017-07-ci-verification.png). Additional existing screenshots are linked in individual implementation records.

## Deliberate model and reasoning choices

The documented PLAN-001 interactions used GPT-6.2 Sol Medium for dependency and traceability planning and Low for finalization. The product owner manually verified GPT-6.2 Sol High for ARCH-003 design/finalization. IMP-015 and IMP-017 record GPT-6.2 Sol High for asynchronous financial consistency, recovery and cumulative acceptance/debugging. See [planning](plan/PLAN-001.md#requirements-traceability-approach), [security design](design/ARCH-003.md#model-and-reasoning-effort), [worker](implement/IMP-015.md#model-and-reasoning-effort) and [acceptance](implement/IMP-017.md#model-and-reasoning-effort). DISC-001 marks actual settings unrecorded. IMP-018 settings are unconfirmed. No inferred research, execution or model setting is claimed.

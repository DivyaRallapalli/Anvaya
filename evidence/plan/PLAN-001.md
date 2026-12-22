# PLAN-001 — Implementation planning evidence

**Lifecycle stage:** Plan (implementation planning)  
**Deliverable version:** 1.0, Approved  
**Date:** 22 December 2026

## Objective and inputs

Convert the approved MVP requirements and architecture into a dependency-aware, reviewable implementation roadmap for one developer using OpenAI Codex.

- [DISC-001](../../docs/discovery/problem-understanding.md)
- [REQ-001](../../docs/requirements/product-requirements.md)
- [ARCH-001](../../docs/architecture/high-level-architecture.md)
- [ARCH-002](../../docs/architecture/domain-model-and-database-design.md)
- [ARCH-003](../../docs/architecture/api-contracts-and-security-design.md)
- [OpenAPI 3.1](../../docs/architecture/openapi.yaml)

## Codex contributions and sequencing rationale

Codex inspected the documentation-only repository and clean initial working tree, consulted the approved requirement, domain, database, HTTP and security designs, and produced the task roadmap, cumulative gates, requirement map, risks, completion checklist and root repository instructions. It proposed 18 implementation tasks and seven milestones, with local and CI tooling established first. The product owner approved PLAN-001 version 1.0; subsequent implementation changes remain subject to human review.

The key sequencing choice is to implement secure link issuance before activation, because obligation and initial link issuance must commit atomically. Draft and reviewed preview come before activation; reporting derives from authoritative records and is integrated as manual, reversal, cancellation and simulated payment behavior lands. Manual payment and cancellation come before durable results so result tests can exercise both winning orders against existing financial commands. Simulation initiation/timeout and worker/result acceptance are separate review units with a common transaction protocol; the payer action is exposed when the durable result path is ready. Reminders require current state and exact link, and full acceptance precedes release authorization. Tests accompany every slice.

## Product owner approval and refinements

On 22 December 2026, the product owner explicitly approved all 18 implementation tasks, seven milestone gates, requirements traceability, model and reasoning-effort recommendations, and AGENTS.md. The approved MVP scope and implementation sequence are retained.

The product owner clarified that implementation documentation and evidence should remain concise; applicable slices should include frontend functionality and automated testing; local container and build reproducibility should be established early with deployment compatibility blockers discovered before release preparation; local CI-equivalent results must be distinguished from actual GitHub Actions results; and environment confirmation and explicit release authorization belong in IMP-018. Codex incorporated these clarifications without introducing architecture decisions.

## Alternatives and trade-offs

- A backend-first build would make it easy to defer browser integration but delay learning about contract and collector/payer workflow issues. Vertical slices provide early feedback while shared foundations avoid repeated transport and security wiring.
- Grouping draft, activation and links in one large interaction would obscure transaction and crypto review. Separating credential services from activation preserves the approved atomic issuance while making review manageable.
- Implementing all financial paths in one task would reduce milestone count but make race regressions harder to isolate. Manual confirmation, correction/cancellation, initiation/timeout and durable result processing are individually testable, with final concurrency verification when all participants in the races exist.
- A final-only testing phase would concentrate defects and evidence late. Cumulative gates require schema and contract validation, slice tests, security and browser checks from the start. Final acceptance adds measured workload and full regression.
- Extra infrastructure, automated recurrence/reminders and other enhancements would expand the approved MVP and are deferred. Engineering versions, repository conventions and release environment remain implementation decisions within approved architecture.

## Requirements traceability approach

The plan maps each P0 identifier to at least one named task and validation gate. REQ-001 §14 supplies acceptance criteria; ARCH-002 §11 supplies 46 database checks, ARCH-003 §10 supplies 38 API/security scenarios (API-038 is P1 recovery), and REQ-001 §8 supplies nine end-to-end journeys. OpenAPI operation IDs are allocated to implementation tasks. Each gate accumulates previous tests and the complete MVP gate rechecks all P0. P1 and P2 IDs are explicitly deferred. Coverage represents planning only; no functionality is implemented or verified.

| Interaction | Model | Reasoning effort |
|---|---|---|
| Implementation roadmap, traceability and AGENTS.md | GPT-6.2 Sol | Medium |
| Product owner approval and plan finalization | GPT-6.2 Sol | Low |

Medium reasoning effort was selected for implementation planning
because it required dependency analysis, decomposition of approved
requirements, milestone sequencing and validation planning.

Low reasoning effort was selected for finalization because the
implementation sequence and decisions had already been reviewed
and approved by the product owner.

## Deliverables

- [Implementation plan](../../docs/planning/implementation-plan.md)
- [Root repository instructions](../../AGENTS.md)
- [PLAN-001 evidence (this document)](PLAN-001.md)

## Actual document checks

- Compared the PRD priority rows with the plan traceability and deferral lists. All 47 functional and 12 non-functional P0 requirements (59 total) are mapped, with zero uncovered P0 requirements. All 10 P1 and five P2 identifiers are explicitly deferred.
- Checked 18 unique task identifiers, 21 direct prerequisite references ordered before their dependent tasks, all task references and seven distinct milestone gates. Confirmed all 38 OpenAPI operation IDs occur in the task descriptions.
- Reviewed the task scopes against the approved eight modules, twelve tables, atomic activation and linkage, obligation-first transaction protocol, durable work, exact money representation, guest/session separation and P0/P1 boundary. Reviewed AGENTS.md against the same decisions and checked the repository instructions avoid unestablished build commands.
- Validated the 24 relative repository links in the three deliverables. Git status showed only the three new requested Markdown deliverables (the planning directory is displayed as a directory by Git).

## Validation limitations

This is repository-local planning and static document validation. No application code, migrations, infrastructure configuration, build/test commands, runtime/security tests, performance measurements, implementation results were produced. No previously approved product or architecture document was changed. No staging, commit or push is authorized. Version pins and command selection remain engineering foundation decisions. Operational environment confirmation and explicit release authorization are deferred to IMP-018.

## Visual evidence

- [Implementation plan and verification](screenshots/PLAN-001-01-implementation-plan.png)
- [Human approval and refinements](screenshots/PLAN-001-02-human-approval.png)
- [Final deliverables](screenshots/PLAN-001-03-final-deliverables.png)
# IMP-017 workload verification

**Result: PASSED (local NFR-008).** 204/204 measured interactive requests succeeded within 2 seconds (100%; target ≥95%). Duration 97.538 seconds. Median 8.69 ms, p95 29.94 ms, maximum 34.68 ms.

## Dataset and execution

- Actual fresh isolated PostgreSQL database: 100 fictional participants, one reusable roster, 12 collection cycles (11 activated, one draft for preview), 1,100 issued obligations and initial links. Past and future due dates alternated. 12 manual confirmations and reversals, one subsequently accepted simulation.
- Five simultaneous users modeled as one authenticated collector and four independent guest clients, each scoped to its own private link. Twelve iterations, eight seconds of think time per client per iteration. Each collector iteration reads the roster, cycles, obligations, preview and reconciliation and performs a profile update, manual confirmation and reversal. Guest clients retrieve their individual payment request in parallel. The first requests in each workload start are concurrent; no multi-collector or production-traffic capacity claim.
- Node 24.21.0 built-in HTTP fetch, loopback to the packaged Spring Boot application. Each measurement includes request, response retrieval and JSON parsing. Fixture setup and the separate simulation observation are excluded from concurrent interactive timing. All HTTP statuses are checked against the approved operation outcomes. Median and p95 use nearest-rank percentiles; timings are rounded to two decimals.
- Host macOS 26.3, arm64 Mac15,6, 11 logical CPUs, 18 GiB RAM. Docker Engine 29.10.2 / Compose 5.8.1, VM 11 CPUs / 7.75 GiB RAM; PostgreSQL 17.12 official image. OpenJDK 21.0.1, Spring Boot 3.5.16. Private management listener and loopback HTTP, `local,demo` profiles, default durable simulation delay 5 s, poll 1 s, lease 30 s. Default pool settings.
- Fixture creation used an isolated general collector budget of 1,000/minute (registration/auth/sign-in 80/500/100) to permit rapid setup. The measured pacing was at most 13 collector requests per eight seconds (below 120/minute in steady state); the raised general admission budget remained in effect for this run, so its default threshold was not part of the performance result. Guest and financial command budgets remained at their approved defaults. No rate denials in the valid measurement.

## Interactive latency

| Operation | Requests | Successful | Failed | Median ms | p95 ms | Max ms | Within 2 s |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `listParticipants` | 12 | 12 | 0 | 19.01 | 25.05 | 25.05 | 12/12 (100%) |
| `getGuestPaymentRequest` | 48 | 48 | 0 | 25.45 | 30.44 | 31.36 | 48/48 (100%) |
| `listGroups` | 12 | 12 | 0 | 12.21 | 17.80 | 17.80 | 12/12 (100%) |
| `listMembers` | 12 | 12 | 0 | 12.18 | 14.24 | 14.24 | 12/12 (100%) |
| `listCollections` | 12 | 12 | 0 | 23.57 | 34.68 | 34.68 | 12/12 (100%) |
| `getCollection` | 12 | 12 | 0 | 7.28 | 9.41 | 9.41 | 12/12 (100%) |
| `listObligations` | 12 | 12 | 0 | 6.73 | 10.72 | 10.72 | 12/12 (100%) |
| `listObligations (filtered)` | 12 | 12 | 0 | 6.58 | 7.85 | 7.85 | 12/12 (100%) |
| `previewCollection` | 12 | 12 | 0 | 7.84 | 14.45 | 14.45 | 12/12 (100%) |
| `getReconciliation` | 12 | 12 | 0 | 5.04 | 8.45 | 8.45 | 12/12 (100%) |
| `getObligation` | 12 | 12 | 0 | 5.97 | 14.43 | 14.43 | 12/12 (100%) |
| `updateParticipant` | 12 | 12 | 0 | 4.29 | 7.15 | 7.15 | 12/12 (100%) |
| `confirmManualPayment` | 12 | 12 | 0 | 5.21 | 11.47 | 11.47 | 12/12 (100%) |
| `reverseManualPayment` | 12 | 12 | 0 | 4.79 | 8.65 | 8.65 | 12/12 (100%) |
| **Total** | 204 | 204 | 0 | 8.69 | 29.94 | 34.68 | 204/204 (100%) |

## Asynchronous simulation (separate observation)

One attempt initiation returned 202 in 39.39 ms. The durable worker accepted success after 5.295 s of recorded business time (resolvedAt minus initiatedAt); the one-second polling client observed paid at 6.180 s after submission. One success and one accepted record; the intended asynchronous delay is excluded from the common interactive percentile.

## Reproduction and diagnostics

Use the [isolated keyring and Compose instructions](../../README.md), the built combined artifact and a fresh disposable Compose project on a dedicated port. Use the local/demo profile without demo seed, an ephemeral external keyring and `ANVAYA_PUBLIC_ORIGIN=http://127.0.0.1:28090`. Start the server with the isolated fixture admission overrides above, then run:

```sh
ANVAYA_WORKLOAD_ORIGIN=http://127.0.0.1:28090 ANVAYA_WORKLOAD_ISOLATED=1 \
  node frontend/scripts/acceptance-workload.mjs
```

[Harness](../../frontend/scripts/acceptance-workload.mjs) creates fictional data exclusively through approved HTTP routes. It reports aggregate timing/status counts; credentials and private URLs remain in memory. First attempted run encountered 403 on guest GET because Node sends Fetch Metadata without a same-origin header. A second run was stopped after 400 on participant update because the harness omitted two required nullable contact fields. Both were fixture errors; fixed the Origin header and explicit null contacts and created a fresh disposable database for the measured run. The application correctly enforced the contract. Earlier partial runs were excluded from the accepted timing distribution and are recorded in the defect review. No performance-motivated architecture change was needed.

## Restart and integrity

Before and after normal packaged process shutdown/start with the same isolated database and keyring, read-only aggregate counts were identical: 100 participants, 12 cycles, 11 activated, 1,100 obligations, 13 payment records (12 reversed, one active), one attempt, one delivery, one work row. The nine read-only discrepancy checks (missing issued selection, draft issuance, missing initial link, cancelled and paid, amount mismatch, success without record, pending without work, expired pending, revoked recoverable material) and exhausted-work count all returned zero. No domain-row repair performed.

Local latency does not establish production capacity or representative HTTPS/proxy overhead. IMP-018 must repeat the deployed workload and tune admission/hash concurrency on the selected host. See [acceptance evidence](../implement/IMP-017.md), [acceptance matrix](IMP-017-acceptance-matrix.md) and [defect review](../review/IMP-017-defect-review.md).

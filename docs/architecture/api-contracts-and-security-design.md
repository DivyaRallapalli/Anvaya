# ARCH-003 — API Contracts and Security Design

**Project** — Anvaya  
**Version** — 1.0  
**Status** — Approved  
**Date** — 20 December 2026  
**Sources** — [DISC-001](../discovery/problem-understanding.md), [REQ-001 v1.0](../requirements/product-requirements.md), [ARCH-001 v1.0](high-level-architecture.md), [ARCH-002 v1.0](domain-model-and-database-design.md)  
**Contract** — [OpenAPI 3.1 specification](openapi.yaml)

The product owner approved ASD-001 through ASD-009 and the finalization refinements. REQ-001 governs product behavior, ARCH-001 governs the modular monolith and ARCH-002 governs the domain schema and transaction protocols. This document defines the P0 HTTP interface and security boundary. All online payment processing is simulated. Manual payments record collector-confirmed external receipts. No real funds are collected or moved through Anvaya.

## 1. API scope and conventions

Expose purpose-specific REST resources through Spring MVC under `/api/v1`. Use plural resource names, lowercase hyphen-separated path segments and camel-case JSON fields. Use GET for retrieval, POST for creation and explicit domain commands, PUT for complete editable-field replacement or membership inclusion, and DELETE for membership removal. Activation, cancellation, reversal and link management have distinct commands. Compatible additions remain within v1. Breaking changes require a new major version.

Use explicit request/response DTOs and application use cases for the approved modules. Persistence entities, token envelopes, password hashes, worker claims and technical simulation commands remain internal. React and Spring Boot share an HTTPS origin in deployment. The [OpenAPI contract](openapi.yaml) defines public HTTP operations, schemas and examples; handlers and DTOs must conform to it.

### 1.1 Representation and precision

| Value | JSON representation | Server representation and validation |
|---|---|---|
| Ordinary entity ID | Positive canonical decimal string | BIGINT / Java `Long`; range 1–9223372036854775807 |
| Draft version | Nonnegative canonical decimal string | BIGINT / `Long`; range 0–9223372036854775807 |
| Current full amount | Positive decimal string in integer paise | BIGINT; same positive range |
| Aggregate amount | Nonnegative decimal string in integer paise | PostgreSQL NUMERIC, Java `BigInteger` or checked exact arithmetic |
| Potentially unbounded count | Nonnegative decimal string | Exact integer; e.g. `totalItems`, `memberCount` |
| Bounded count, page or attempt number | JSON integer | Collection counts bounded to 500; attempt number positive signed 32-bit integer |
| Manual request ID, result ID, simulated reference | Canonical UUID string | UUID |
| Date | `YYYY-MM-DD` | Strict valid Gregorian `LocalDate` in years 0001–9999, interpreted in IST |
| Absolute timestamp | ISO 8601 date-time with UTC `Z` | `Instant`, TIMESTAMPTZ |
| Currency | `INR` | Fixed for the MVP |

Decimal strings have no sign, leading zeros (except the literal zero), fraction, decimal point or exponent. Check ranges before conversion. Reject JSON numeric identifiers or paise values. JavaScript `Number` cannot safely represent all approved BIGINT values. Use string transport and `BigInt` or exact decimal arithmetic, including INR presentation. Convert arithmetic results back to decimal strings before JSON transport. A guest-visible attempt number is a bounded sequence scoped to the one obligation, while the persisted attempt has a separate BIGINT identity.

```json
{
  "obligationId": "9007199254740993",
  "amountPaise": "50000",
  "currency": "INR",
  "dueDate": "2026-12-18",
  "issuedAt": "2026-12-01T09:00:00Z"
}
```

`50000` paise is ₹500. Never round an individual amount. Compute aggregate sums in NUMERIC or arbitrary precision and completion using exact decimal calculations. `completionPercentDisplay` is a two-decimal string rounded half-up for display, or `null` when active expected is zero. An entirely cancelled collection shows N/A. Preserve the exact totals that form the percentage.

Dates use `Asia/Kolkata`. An unpaid uncancelled obligation becomes overdue on the day after its due date in IST. Past due dates and late payments are valid. Capture one authoritative IST date per coherent report. Manual receipt date may precede issuance but must not be in the future relative to the authoritative IST date at fresh confirmation. It is a collector-entered calendar date; `recordedAt` is an independent server instant. A matching durable replay compares original immutable facts and returns the original record. The five-minute attempt window is elapsed time from the persisted initiation instant. Sample database `clock_timestamp()` after the approved locks and fresh eligibility reads. Equality with deadline means timeout for an unresolved pending attempt.

### 1.2 Requests, validation and pagination

Use `application/json` for request bodies and normal responses. Commands documented with no body accept an empty body. Return resource representations directly and a pagination object for lists. Creation that has a directly retrievable resource may provide its `Location`. Reject duplicate JSON keys, unknown command fields, invalid Unicode, NUL, malformed identifiers, unsupported enums, invalid dates and incompatible channel fields. Avoid implicit coercion, mass assignment and arbitrary dynamic filter or sort expressions. Ownership is always server-derived. Validate syntactic shape and bounds at the HTTP boundary, then validate associations, state, exact amount and uniqueness in the protected domain use case.

Approved input limits:

- Name, display name and title — 1–120 Unicode characters; nonblank.
- Email — maximum 254 characters; supported syntax and canonicalization in §5.1. Optional contact values are null or valid nonblank text.
- Optional phone — maximum 32 characters; allow plausible phone text using digits and international formatting punctuation (plus, spaces, parentheses and hyphen), with at least one digit.
- Correction and cancellation reason — 1–500 characters; nonblank.
- External UPI reference — maximum 256 characters after normalization; remove only the exact Unicode White_Space set specified in ARCH-002 §5.1. Blank becomes null. Keep internal characters and case exactly; no normalization, folding or interpretation of the opaque identifier beyond the approved trim.
- At most 500 selected participants in one collection; reject larger default roster selections with an actionable validation error so a collector can select a bounded subset. Explicit selections have unique IDs. Draft selections may be empty, activation requires at least one eligible participant.
- JSON request body — maximum 256 KiB. Enforce body, header, nesting and input limits before excessive parsing or allocation.

For lists, `page` defaults to 0 and `size` to 25 with maximum 100. Reject negative/out-of-range pagination and arithmetic overflow when computing offsets. All queries are scoped and bounded. Each response uses a coherent snapshot; independent pages may reflect intervening commits. Order participants, groups, memberships (participant ID) and obligations by ID ascending; collections by creation time then ID descending; payments by recording time then ID descending; attempts by attempt number descending; deliveries by processed time then ID descending. Collection list supports `status=DRAFT|ACTIVATED`. Obligation list supports `status=OUTSTANDING|OVERDUE|PAID|CANCELLED`; the Outstanding filter excludes Overdue while outstanding monetary total includes both.

```json
{"items": [], "page": 0, "size": 25, "totalItems": "0"}
```

### 1.3 HTTP and error contracts

Use [RFC 9457 Problem Details](https://www.rfc-editor.org/rfc/rfc9457.html), media type `application/problem+json`, with stable `code`, server-generated `requestId`, optional `detail`, and optional validation `errors` containing `field`, `code`, `message`. `type` is a stable URI under the configured problem-type base. Clients branch on HTTP status and `code`. Generate a fresh server UUID per request; return it as `X-Request-ID` in all API responses and include it in structured logs. Configure proxy-side admission failures to produce the same safe status/problem shape and a server-generated correlation ID, even when the application is not reached. A request correlation ID has a different purpose from a durable manual request UUID.

| HTTP status | Semantics and common application code |
|---|---|
| 200 | Successful retrieval, update, supported command replay, existing pending attempt |
| 201 | New resource created |
| 202 | New simulated attempt and work committed for asynchronous processing |
| 204 | Sign-out or membership removal, empty response body |
| 400 | `MALFORMED_REQUEST` — invalid syntax/JSON, duplicate or unknown fields, invalid path ID, primitive type or unsupported query parameter |
| 401 | `AUTHENTICATION_REQUIRED` or `INVALID_CREDENTIALS` — absent/expired session or failed sign-in |
| 403 | `CSRF_INVALID` or `FORBIDDEN` — missing/invalid CSRF token or prohibited origin/security-boundary action |
| 404 | `RESOURCE_NOT_FOUND` for absent/inaccessible/mismatched owned resources; `INVALID_PAYMENT_LINK` for any invalid guest capability |
| 409 | State or identity conflict, specific codes in §2–4 |
| 413 | `REQUEST_TOO_LARGE` — exceeded configured body size |
| 415 | `UNSUPPORTED_MEDIA_TYPE` — body with unsupported media type |
| 422 | `VALIDATION_FAILED` or specified field/domain code — valid JSON shape with invalid data, required field omissions, full amount, selection or channel validation |
| 429 | `RATE_LIMIT_EXCEEDED` with `Retry-After` in seconds |
| 500 | `INTERNAL_ERROR` — unexpected failure |
| 503 | `TEMPORARY_FAILURE`, `COMMAND_OUTCOME_UNKNOWN`, or `LINK_CREDENTIAL_UNAVAILABLE` when a required key/envelope is unavailable |

For malformed or wrongly typed fields, distinguish decoding failures (400) from values parsed with the expected type that fail domain validation (422). For example, numeric JSON instead of a paise string is 400, whereas a paise string outside the valid range is 422. Invalid query filters/pagination are 400. Apply route/security checks before disclosing resource or domain information. An authenticated request with invalid CSRF is 403. Expired/missing authentication on protected collector operations yields 401, including unsafe operations (configure the security failure handlers to account for filter order). Registration and sign-in require valid CSRF from bootstrap; missing/invalid CSRF there is 403. Guest credentials are validated before obligation-dependent validation or conflict responses. Security-boundary, request-size and pre-authentication rate-limit rejections may occur earlier without disclosing any obligation information. A valid guest link with a failed attempt returns HTTP 200 and the attempt outcome in the body.

All operations may return 400, 429, 500, 503. Collector operations additionally declare 401 and 403; bootstrap account commands declare 403; guest operations declare 403 for prohibited origin/security boundary and generic 404 for invalid credentials. JSON-body operations additionally declare 413, 415 and 422. `COMMAND_OUTCOME_UNKNOWN` applies to unsafe command completion where it cannot be established. The operation-specific errors are in the catalog below and in the OpenAPI responses. No response discloses SQL, database constraint names, stack traces, secrets, sensitive rejected values or unrelated collector information. Safe error summaries distinguish application-specific rejection without exposing the conflicting payment's identity.

```json
{
  "type": "https://anvaya.example/problems/duplicate-upi-reference",
  "title": "Payment reference already recorded",
  "status": 409,
  "code": "DUPLICATE_UPI_REFERENCE",
  "detail": "This reference is associated with an active payment.",
  "requestId": "ca865a94-b4b3-4103-8847-c280807b9478"
}
```

```json
{
  "type": "https://anvaya.example/problems/validation-failed",
  "title": "Validation failed",
  "status": 422,
  "code": "VALIDATION_FAILED",
  "requestId": "ca865a94-b4b3-4103-8847-c280807b9478",
  "errors": [{"field":"amountPaise","code":"MUST_BE_POSITIVE","message":"Enter an amount greater than zero."}]
}
```

## 2. Collector API contracts

Paths are relative to `/api/v1`. The catalog references named schemas in [OpenAPI](openapi.yaml). Access levels are **public** (CSRF bootstrap), **bootstrap** (anonymous or existing session with valid CSRF), **collector** (authenticated owner session), and **collector + CSRF** (unsafe operation with authenticated owner session and valid token). All owned IDs in paths and bodies are checked against the authenticated collector and exact parent scope. Named request schemas define fields and required/nullable values; §1 and the operation notes define validation. Common HTTP errors from §1.3 apply to every relevant operation. Each `404` in the collector catalog means `RESOURCE_NOT_FOUND`.

### Account

| Method and path | Access | Request | Success | Specific errors | PRD |
|---|---|---|---|---|---|
| `GET /auth/csrf` | Public | No body | `200` `CsrfBootstrap` | Common errors | FR-001, FR-002, FR-003, NFR-004 |
| `POST /auth/register` | Bootstrap + CSRF | `RegisterRequest` | `201` `Account` | `409 EMAIL_ALREADY_REGISTERED`, `422 PASSWORD_POLICY_VIOLATION` | FR-001 |
| `POST /auth/sign-in` | Bootstrap + CSRF | `SignInRequest` | `200` `Account` | `401 INVALID_CREDENTIALS` | FR-002, NFR-004 |
| `POST /auth/sign-out` | Collector + CSRF | No body | `204` empty | Common errors | FR-002 |
| `GET /auth/me` | Collector | No body | `200` `Account` | Common errors | FR-003 |

### Participants and groups

| Method and path | Access | Request | Success | Specific errors | PRD |
|---|---|---|---|---|---|
| `POST /participants` | Collector + CSRF | `ParticipantCreate` | `201` `Participant` | Common errors | FR-005 |
| `GET /participants` | Collector | No body; `page`, `size` | `200` `ParticipantPage` | Common errors | FR-005 |
| `GET /participants/{p}` | Collector | No body | `200` `Participant` | `404 RESOURCE_NOT_FOUND` | FR-005 |
| `PUT /participants/{p}` | Collector + CSRF | `ParticipantUpdate` | `200` `Participant` | `404 RESOURCE_NOT_FOUND` | FR-005, FR-014 |
| `POST /groups` | Collector + CSRF | `GroupCreate` | `201` `Group` | Common errors | FR-006 |
| `GET /groups` | Collector | No body; `page`, `size` | `200` `GroupPage` | Common errors | FR-006, FR-007 |
| `GET /groups/{g}` | Collector | No body | `200` `Group` | `404 RESOURCE_NOT_FOUND` | FR-006, FR-007 |
| `GET /groups/{g}/members` | Collector | No body; `page`, `size` | `200` `ParticipantPage` | `404 RESOURCE_NOT_FOUND` | FR-006, FR-007, FR-008 |
| `PUT /groups/{g}/members/{p}` | Collector + CSRF | No body | `201` `Membership`, `200` `Membership` | `404 RESOURCE_NOT_FOUND` | FR-006 |
| `DELETE /groups/{g}/members/{p}` | Collector + CSRF | No body | `204` empty | `404 RESOURCE_NOT_FOUND` | FR-008 |

### Collections

| Method and path | Access | Request | Success | Specific errors | PRD |
|---|---|---|---|---|---|
| `POST /collections` | Collector + CSRF | `CollectionCreate` | `201` `Collection` | `404 RESOURCE_NOT_FOUND`, `422 INVALID_PARTICIPANT_SELECTION` | FR-011, FR-012, FR-057 |
| `PUT /collections/{c}/draft` | Collector + CSRF | `DraftUpdate` | `200` `Collection` | `404 RESOURCE_NOT_FOUND`, `409 STALE_DRAFT_VERSION`, `409 COLLECTION_ACTIVATED`, `422 INVALID_PARTICIPANT_SELECTION` | FR-057, FR-014 |
| `GET /collections/{c}/preview` | Collector | No body | `200` `Preview` | `404 RESOURCE_NOT_FOUND`, `409 COLLECTION_ACTIVATED` | FR-015 |
| `POST /collections/{c}/activate` | Collector + CSRF | `ActivationRequest` | `200` `ActivationResult` | `404 RESOURCE_NOT_FOUND`, `409 STALE_DRAFT_VERSION`, `409 ROSTER_CHANGED`, `422 EMPTY_PARTICIPANT_SELECTION` | FR-013, FR-014, FR-015 |
| `GET /collections` | Collector | No body; `page`, `size`; optional `status` | `200` `CollectionPage` | Common errors | FR-035, FR-036, FR-037, FR-038, FR-040 |
| `GET /collections/{c}` | Collector | No body | `200` `Collection` | `404 RESOURCE_NOT_FOUND` | FR-035, FR-036, FR-038 |

### Obligations and payments

| Method and path | Access | Request | Success | Specific errors | PRD |
|---|---|---|---|---|---|
| `GET /collections/{c}/obligations` | Collector | No body; `page`, `size`; optional `status` | `200` `ObligationPage` | `404 RESOURCE_NOT_FOUND`, `409 COLLECTION_NOT_ACTIVATED` | FR-035, FR-036, FR-037, FR-038, FR-039 |
| `GET /obligations/{o}` | Collector | No body | `200` `ObligationDetail` | `404 RESOURCE_NOT_FOUND` | FR-035, FR-038 |
| `POST /obligations/{o}/cancel` | Collector + CSRF | `ReasonRequest` | `200` `Obligation` | `404 RESOURCE_NOT_FOUND`, `409 ALREADY_PAID`, `409 OBLIGATION_CANCELLED` | FR-058, FR-044 |
| `GET /collections/{c}/reconciliation` | Collector | No body | `200` `Reconciliation` | `404 RESOURCE_NOT_FOUND`, `409 COLLECTION_NOT_ACTIVATED` | FR-036, FR-037, FR-038, FR-040, FR-048 |
| `POST /obligations/{o}/manual-payments` | Collector + CSRF | `ManualPaymentRequest` | `201` `ManualPaymentResult`, `200` `ManualPaymentResult` | `404 RESOURCE_NOT_FOUND`, `409 ALREADY_PAID`, `409 OBLIGATION_CANCELLED`, `409 DUPLICATE_UPI_REFERENCE`, `409 MANUAL_REQUEST_CONFLICT`, `422 FULL_AMOUNT_REQUIRED`, `422 INVALID_PAYMENT_FIELDS` | FR-029, FR-030, FR-031, FR-032, FR-033, FR-044, FR-045, FR-046, FR-047 |
| `POST /obligations/{o}/payments/{p}/reverse` | Collector + CSRF | `ReasonRequest` | `200` `Payment` | `404 RESOURCE_NOT_FOUND`, `409 PAYMENT_ALREADY_REVERSED`, `409 PAYMENT_NOT_REVERSIBLE` | FR-046, FR-047, FR-048 |
| `GET /obligations/{o}/payments` | Collector | No body; `page`, `size` | `200` `PaymentPage` | `404 RESOURCE_NOT_FOUND` | FR-028, FR-033, FR-038, FR-047 |
| `GET /obligations/{o}/payments/{p}` | Collector | No body | `200` `Payment` | `404 RESOURCE_NOT_FOUND` | FR-028, FR-038, FR-047 |
| `GET /obligations/{o}/attempts` | Collector | No body; `page`, `size` | `200` `AttemptPage` | `404 RESOURCE_NOT_FOUND` | FR-038, FR-060 |
| `GET /obligations/{o}/attempts/{a}/deliveries` | Collector | No body; `page`, `size` | `200` `ResultDeliveryPage` | `404 RESOURCE_NOT_FOUND` | FR-043, FR-059, FR-060 |

### Payment links and reminders

| Method and path | Access | Request | Success | Specific errors | PRD |
|---|---|---|---|---|---|
| `GET /obligations/{o}/payment-link` | Collector | No body | `200` `Link` | `404 RESOURCE_NOT_FOUND`, `503 LINK_CREDENTIAL_UNAVAILABLE` | FR-018, FR-019, FR-020, FR-021, FR-022 |
| `POST /obligations/{o}/payment-links/{l}/revoke` | Collector + CSRF | No body | `200` `Link` | `404 RESOURCE_NOT_FOUND` | FR-020, FR-022 |
| `POST /obligations/{o}/payment-links/{l}/regenerate` | Collector + CSRF | No body | `201` `Link` | `404 RESOURCE_NOT_FOUND`, `409 STALE_PAYMENT_LINK`, `409 ALREADY_PAID`, `409 OBLIGATION_CANCELLED`, `503 LINK_CREDENTIAL_UNAVAILABLE` | FR-022 |
| `POST /obligations/{o}/reminder/prepare` | Collector + CSRF | No body | `200` `Reminder` | `404 RESOURCE_NOT_FOUND`, `409 OBLIGATION_NOT_PAYABLE`, `409 PAYMENT_LINK_NOT_VALID`, `503 LINK_CREDENTIAL_UNAVAILABLE` | FR-050, FR-051 |
| `POST /obligations/{o}/reminder/authorize-copy` | Collector + CSRF | `AuthorizeCopy` | `200` `Reminder` | `404 RESOURCE_NOT_FOUND`, `409 OBLIGATION_NOT_PAYABLE`, `409 PAYMENT_LINK_NOT_VALID`, `409 STALE_PAYMENT_LINK`, `503 LINK_CREDENTIAL_UNAVAILABLE` | FR-052, FR-053 |

### 2.1 Account and roster DTOs

`CsrfBootstrap` contains `token` and `headerName` (`X-CSRF-TOKEN`). Registration accepts `displayName`, `email`, `password`; sign-in accepts `email`, `password`. `Account` exposes `id`, `displayName`, `email`. Registration creates the account and sign-in establishes the authenticated session. Sign-out has no request or response body. Account authentication behavior is defined in §5.

`ParticipantCreate` accepts mandatory `name` and optional `contactEmail`, `contactPhone`; omitted contacts become null. `ParticipantUpdate` requires all three keys; null clears a contact. `Participant` contains `id`, `name`, `contactEmail`, `contactPhone`, `createdAt`, `updatedAt`. Participant profile changes preserve the issued historical name.

`GroupCreate` accepts `name`. `Group` contains `id`, `name`, `memberCount` (decimal string), `createdAt`, `updatedAt`. Membership inclusion/removal has no request body. `Membership` contains `groupId`, `participantId`, `joinedAt`. Inclusion is idempotent, returning original membership on repeat. Removal returns 204 for an already absent association when both parents are owned. Group lock precedes modification; removal never deletes issued obligations. Deletion or reassignment of a historical participant is outside P0.

### 2.2 Draft, preview, activation and dashboard

`CollectionCreate` accepts `groupId`, `title`, `amountPaise`, `dueDate` and optional `participantIds`. Omission selects the current roster under group lock; an explicit selection is checked against that roster. Repeat collection creation uses this same endpoint and creates independent terms and identity.

`DraftUpdate` accepts `expectedDraftVersion`, `title`, `amountPaise`, `dueDate`, `participantIds` (required full edited selection). The source group remains fixed. Validate the version and selected current members under group/cycle locks, then increment `draftVersion` on commit. The group association and terms of an activated cycle are immutable.

`Collection` returns `id`, `groupId`, `title`, `amountPaise`, `currency`, `dueDate`, `status`, `draftVersion`, `createdAt`, `updatedAt`, `activatedAt`, `selectedParticipantCount`, `projectedExpectedPaise`, `totals`. Drafts have null `activatedAt` and `totals`, and a projected expected amount. Activated cycles have non-null `activatedAt` and `totals`, null projected amount. Dashboard uses the collection page and collection reconciliation endpoint. A collection detail response and reconciliation include coherent current totals, with no payment-state counter persisted.

`Preview` returns `collectionId`, `draftVersion`, title, amount, currency, due date, `participants` (each `id`, `name`, `currentGroupMember`), `participantCount`, `projectedExpectedPaise`, `canActivate`, `validationIssues` (field/code/message). Preview renders the saved selection, including removed members as ineligible. New members are excluded until the collector selects them. Names are captured from current profile rows at activation under the approved participant locks.

`ActivationRequest` requires `reviewedDraftVersion`. `ActivationResult` returns `collectionId`, `status=ACTIVATED`, `draftVersion`, `issuedObligationCount`, original `activatedAt`, `replayed`. Activation locks group, cycle, selected participant rows; checks version, current memberships and nonempty roster; issues exactly one obligation and one initial link per selected participant; verifies completeness and commits activation atomically. Already activated returns existing issuance facts with `replayed: true`, even if the roster has subsequently changed. Refresh and edit if stale or membership removed.

Illustrative request and responses for three selected participants, each owing ₹1,000:

```http
POST /api/v1/collections
Content-Type: application/json
```

```json
{
  "groupId":"21", "title":"December tuition fees", "amountPaise":"100000",
  "dueDate":"2026-12-15", "participantIds":["51","52","53"]
}
```

After edits, preview version 2:

```json
{
  "collectionId":"42", "draftVersion":"2", "title":"December tuition fees",
  "amountPaise":"100000", "currency":"INR", "dueDate":"2026-12-15",
  "participants":[
    {"id":"51","name":"Arjun Rao","currentGroupMember":true},
    {"id":"52","name":"Meera Shah","currentGroupMember":true},
    {"id":"53","name":"Kabir Jain","currentGroupMember":true}
  ], "participantCount":3,"projectedExpectedPaise":"300000",
  "canActivate":true,"validationIssues":[]
}
```

```http
POST /api/v1/collections/42/activate
```

```json
{"reviewedDraftVersion":"2"}
```

200 result:

```json
{"collectionId":"42","status":"ACTIVATED","draftVersion":"2","issuedObligationCount":3,"activatedAt":"2026-12-20T08:30:00Z","replayed":false}
```

### 2.3 Obligation, payment and report DTOs

`Obligation` contains `id`, `collectionId`, `participantId`, `participantNameAtIssue`, `amountPaise`, `currency`, `dueDate`, `status`, `issuedAt`, `cancellation` (null or `cancelledAt`, `cancelledBy`, `reason`). `ObligationDetail` adds nullable `activePayment` and `latestAttempt`. Derived statuses follow REQ-001 §9 and ARCH-002 §6: paid/cancelled are mutually exclusive; otherwise outstanding/overdue determined by IST due date. Pending attempts neither pay nor reserve an obligation. Cancellation requires `ReasonRequest.reason`; an accepted cancellation is irreversible and retains audit fields. Targeted obligation or attempt retrieval resolves expired pending attempts through the normal protected timeout transaction.

`Reconciliation` contains `collectionId`, `asOf`, `businessDate`, `currency`, `totals`, `obligationCounts` (`paid`, `outstanding`, `overdue`, `cancelled`). `Totals` contains `expectedPaise`, `collectedPaise`, `outstandingPaise`, `overduePaise`, `cancelledPaise`, `completionPercentDisplay`. Apply ARCH-002 §9: expected includes uncancelled obligations, collected only active payments, outstanding all unpaid uncancelled sums, overdue the late subset, cancelled separately. Use one statement snapshot or read-only REPEATABLE READ with one captured IST date. Expect `expected = collected + outstanding`; pending, failed and reversed records add zero collected value. Do not join attempts/deliveries into aggregates and multiply rows.

Example after one ₹1,000 payment in the three-obligation cycle:

```json
{
  "collectionId":"42","asOf":"2026-12-20T08:41:00Z","businessDate":"2026-12-20","currency":"INR",
  "totals":{"expectedPaise":"300000","collectedPaise":"100000","outstandingPaise":"200000","overduePaise":"200000","cancelledPaise":"0","completionPercentDisplay":"33.33"},
  "obligationCounts":{"paid":1,"outstanding":0,"overdue":2,"cancelled":0}
}
```

`ManualPaymentRequest` requires `manualRequestId`, `channel` (`MANUAL_CASH` or `MANUAL_UPI`), `amountPaise`, `paymentDate`, and optional `externalUpiReference`. Cash requires the reference to be absent after normalization (null); UPI permits absence or normalized nonblank value. Validate amount against immutable issued amount and current eligibility. Server supplies collector actor and decision time.

`Payment` contains `id`, `obligationId`, `channel`, `amountPaise`, `currency`, `attemptId`, `simulatedReference`, `manualRequestId`, `paymentDate`, `externalUpiReference`, `recordedBy`, `recordedAt`, `status` (`ACTIVE` or `REVERSED`), `reversal` (null or `reversedAt`, `reversedBy`, `reason`). Simulated payment requires attempt ID and unique simulated reference; all manual-specific fields null. Manual payment requires original request ID, payment date and recording collector; simulated-specific fields null. UPI reference is nullable only applicable to manual UPI. Reversal is restricted to active manual payments. `ManualPaymentResult` adds `replayed`, true for matching prior requests and false for creation. `ReasonRequest` contains `reason`. A manual record is immutable except reversal audit fields. Original request identity survives reversal.

Example manual confirmation:

```http
POST /api/v1/obligations/501/manual-payments
```

```json
{
  "manualRequestId":"aeeb1099-3947-4d13-a536-6d706a0676ee","channel":"MANUAL_UPI",
  "amountPaise":"100000","paymentDate":"2026-12-19","externalUpiReference":" ABC123 "
}
```

201 result:

```json
{
  "id":"801","obligationId":"501","channel":"MANUAL_UPI","amountPaise":"100000","currency":"INR",
  "attemptId":null,"simulatedReference":null,"manualRequestId":"aeeb1099-3947-4d13-a536-6d706a0676ee",
  "paymentDate":"2026-12-19","externalUpiReference":"ABC123","recordedBy":"101","recordedAt":"2026-12-20T08:40:00Z",
  "status":"ACTIVE","reversal":null,"replayed":false
}
```

```http
POST /api/v1/obligations/501/payments/801/reverse
```

```json
{"reason":"Payment attributed to the incorrect participant."}
```

After reversal, a matching retry of the original manual command returns 200:

```json
{
  "id":"801","obligationId":"501","channel":"MANUAL_UPI","amountPaise":"100000","currency":"INR",
  "attemptId":null,"simulatedReference":null,"manualRequestId":"aeeb1099-3947-4d13-a536-6d706a0676ee",
  "paymentDate":"2026-12-19","externalUpiReference":"ABC123","recordedBy":"101","recordedAt":"2026-12-20T08:40:00Z",
  "status":"REVERSED","reversal":{"reversedBy":"101","reversedAt":"2026-12-20T08:45:00Z","reason":"Payment attributed to the incorrect participant."},"replayed":true
}
```

`Attempt` includes `id`, `obligationId`, `attemptNumber`, `status` (`PENDING`, `SUCCEEDED`, `FAILED`), `initiatedAt`, `deadlineAt`, `resolvedAt`, `failureReason`, `acceptedPaymentId`. Pending resolution/payment/reason fields are null. Successful attempt has an accepted payment and resolution before deadline, without a failure reason. Failed attempt has its resolution and one approved reason (`SIMULATED_FAILURE`, `TIMEOUT`, `ALREADY_PAID`, `OBLIGATION_CANCELLED`), no accepted payment. `ResultDelivery` includes `id`, `attemptId`, `resultId`, `receivedOutcome`, `classification`, `disposition`, `reasonCode`, `receivedAt`, `processedAt`. Classifications are FIRST, DUPLICATE, CONFLICTING and LATE; dispositions are ACCEPTED_SUCCESS, ACCEPTED_FAILURE, REJECTED_PAID, REJECTED_CANCELLED, TIMED_OUT, PRESERVED_TERMINAL, matching ARCH-002 §7.4. Each committed occurrence is independently traceable. Result occurrence history is read-only and owner-scoped.

### 2.4 Link and reminder DTOs

`Link` includes `id`, `obligationId`, `status` (`VALID` or `REVOKED`), `previousLinkId`, `issuedAt`, `revokedAt`, `shareUrl`. For a valid link, URL is recovered under the owner-scoped obligation/exact-link locking discipline and `revokedAt` is null. Latest revoked link returns its metadata with null URL. A link can remain valid while its obligation is paid/cancelled to show current status. Regeneration requires unpaid/uncancelled and the expected latest endpoint (`l`), even if separately revoked. Exact-link repeat revocation returns original state. Generate new URLs using the configured trusted public origin. Never return raw token digest, ciphertext, encryption key metadata or secrets beyond the authorized share URL.

```json
{
  "id":"702","obligationId":"501","status":"VALID","previousLinkId":"701",
  "issuedAt":"2026-12-20T09:00:00Z","revokedAt":null,
  "shareUrl":"https://anvaya.example/pay#AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
}
```

All URLs and credentials in examples are fictional. Some contract examples illustrate independent command branches (such as cancellation and cash confirmation).

`Reminder` contains `obligationId`, `linkId`, `message`, `validatedAt`. Prepare checks ownership, unpaid/uncancelled status and current valid link under obligation/exact-link locks; generate purpose, full INR amount, date and private share URL. `AuthorizeCopy` requires `reviewedLinkId`. Final check must validate exactly the reviewed link and current eligibility. For replaced or revoked links require re-preparation, returning `STALE_PAYMENT_LINK` if a successor exists or `PAYMENT_LINK_NOT_VALID` if no valid reviewed link remains. Paid/cancelled returns `OBLIGATION_NOT_PAYABLE`.

```json
{
  "obligationId":"501","linkId":"702",
  "message":"Reminder: December tuition fees of ₹1,000 were due on 15 December 2026. Payment request: https://anvaya.example/pay#AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
  "validatedAt":"2026-12-20T09:05:00Z"
}
```

The frontend requests authorization on user-initiated Copy, then attempts to copy the returned fresh text. Show “Copied” only after fulfillment of the clipboard write. If clipboard permissions, availability, secure-context restrictions or user-activation timing prevent copying, show the fresh text in a selectable field and a clear user-initiated copy control (keyboard/manual selection as fallback). If the user initiates another copy attempt through Anvaya, reauthorize current eligibility and exact link before displaying/copying the newly validated text; if a copy cannot be confirmed, display instructions, not success. Do not claim delivery. No P0 reminder store. Authorization reflects the server-side check at `validatedAt`; another command can commit afterward and earlier copied or manually selected content may later be sent externally.

## 3. Guest payer API and simulation

The `/pay` React route serves a generic application shell. It has no obligation projection in its initial HTML. Guest API authorization is entirely separate from collector session authentication: resolve one valid capability for every request; ignore collector cookies even when the payer is an authenticated collector in the same browser. Do not load or create a collector security context, create a collector session, update collector session activity, or grant collector privileges through guest requests. The guest frontend uses `credentials: 'omit'` for API fetches. The server remains correct even if a cookie is supplied by a caller.

| Method and path | Access | Request | Success | Specific errors | PRD |
|---|---|---|---|---|---|
| `GET /guest/payment-request` | `PaymentLink` authorization header | No body | `200 GuestPaymentRequest` | `404 INVALID_PAYMENT_LINK` | FR-018, FR-019, FR-020, FR-021, FR-025, FR-027 |
| `POST /guest/payment-request/attempts` | `PaymentLink` authorization header | `GuestInitiateRequest` | `202 GuestInitiationResult` new attempt; `200 GuestInitiationResult` existing eligible pending attempt | `404 INVALID_PAYMENT_LINK`, `409 ALREADY_PAID`, `409 OBLIGATION_CANCELLED`, `409 ATTEMPT_STATE_CHANGED` | FR-024, FR-025, FR-026, FR-027, FR-059 |

The common errors in §1.3 also apply. One retrieval endpoint supports opening, status polling and recovery after interruption. It returns an authorized current status, resolving expired pending attempts before the response. GET resolves elapsed timeout as an authoritative maintenance transition and cannot initiate or accept payment. The capability supplies the obligation scope. Guest APIs accept no arbitrary obligation, participant, collector, payment or result identifiers.

`GuestPaymentRequest` contains `collectorDisplayName`, `participantLabel`, `collectionTitle`, `amountPaise`, `currency`, `dueDate`, `obligationStatus`, `canStartNewAttempt`, nullable `latestAttempt` and nullable `pollAfterSeconds`. Derive a short label from the immutable issued participant name, for example initials of up to two name components or a short generic label when necessary. Exclude full identifiers, participant contacts, account email, unrelated records, manual receipt details, correction reasons, tokens and worker diagnostics. Valid links continue displaying paid/cancelled status. The attempt and obligation statuses are separate. `canStartNewAttempt` is true for outstanding/overdue obligations with no pending attempt (initial or eligible retry). Suggest polling every three seconds for pending outcomes; no polling hint when no pending attempt remains. Actual authoritative deadline and rate limits govern.

`GuestAttempt` exposes only `attemptNumber`, `status`, `initiatedAt`, `deadlineAt`, `resolvedAt`, `failureReason`. `GuestInitiateRequest` contains exactly `expectedLatestAttemptNumber` (required nullable positive integer). `GuestInitiationResult` contains `obligationStatus`, `canStartNewAttempt`, non-null `latestAttempt` and `pollAfterSeconds`. Its new and reused eligible attempts are pending at response snapshot. Follow §4 locking and state semantics.

### 3.1 Capability transport alternatives and approved flow

| Alternative | Benefits and trade-offs |
|---|---|
| Shared URL fragment combined with explicit authorization header (approved) | Fragment is absent from initial HTTP URL and ordinary reverse-proxy URL logs; JavaScript extraction and memory-only recovery trade-off. |
| Appropriately protected URL path | Straightforward navigation and reload, but token-bearing paths require exceptional proxy, referrer, browser-history, cache and tracing protections. |
| Explicit authorization header alone | Suitable API boundary; a separate secure mechanism is needed to deliver the credential to a browser opening a shared payment link. |

Use `https://anvaya.example/pay#<opaque-token>`. On opening, React extracts the fragment immediately and invokes `history.replaceState` to remove it before further initialization, rendering sensitive data or making guest requests. Store the token in component/application memory only. Never persist the token in local storage, session storage, IndexedDB, cookies, service workers, URLs after extraction, logs or analytics. Send it on every privileged guest request using:

```http
Authorization: PaymentLink <43-character-base64url-token>
```

Define the `PaymentLink` OpenAPI security scheme as an explicit `Authorization` header API key whose full value includes the `PaymentLink` scheme. Require exactly one correctly formed header and validate canonical token bytes. Do not accept a token through a query string, cookie, request body or alternate header. Use no third-party scripts/analytics on the payer shell and no referrer/caching of sensitive responses. Remove token state on departure or invalidation. Browser extensions, copied URLs, messaging systems and transient history may still see a valid shared link.

A reload after the fragment has been removed loses the in-memory credential. Display “Reopen the original payment link to continue.” This is the approved intentional security/usability trade-off. Reopening the original valid link recovers the current obligation and latest recorded attempt; a pending attempt survives closing the browser. A replacement link sees the same original attempt when applicable.

### 3.2 Guest workflow example

```http
GET /api/v1/guest/payment-request
Authorization: PaymentLink <opaque-token>
```

```json
{
  "collectorDisplayName":"Ananya Sharma","participantLabel":"A. R.","collectionTitle":"December tuition fees",
  "amountPaise":"100000","currency":"INR","dueDate":"2026-12-15","obligationStatus":"OVERDUE",
  "canStartNewAttempt":true,"latestAttempt":null,"pollAfterSeconds":null
}
```

```http
POST /api/v1/guest/payment-request/attempts
Authorization: PaymentLink <opaque-token>
Content-Type: application/json
```

```json
{"expectedLatestAttemptNumber":null}
```

202 after attempt/work commit:

```json
{
  "obligationStatus":"OVERDUE","canStartNewAttempt":false,
  "latestAttempt":{"attemptNumber":1,"status":"PENDING","initiatedAt":"2026-12-20T09:10:00Z","deadlineAt":"2026-12-20T09:15:00Z","resolvedAt":null,"failureReason":null},
  "pollAfterSeconds":3
}
```

The original attempt may fail or expire. A valid retrieval after recorded failure yields the same attempt number, original times and recorded reason with `canStartNewAttempt: true` when still payable. Deliberate retry:

```json
{"expectedLatestAttemptNumber":1}
```

The server creates distinct attempt 2 with a new initiation and exactly five-minute deadline if eligible and latest failed attempt matches. Existing eligible unresolved pending attempt returns 200 with the original number and deadline. A delayed request referencing a preceding attempt cannot create another attempt after the latest attempt has failed. When expected number mismatches and there is no eligible pending attempt, return 409 `ATTEMPT_STATE_CHANGED`; retrieve current status before a deliberate retry. Paid or cancelled cannot initiate, including when a prior pending attempt still exists.

Missing, malformed, manipulated, unknown and revoked capabilities use the same generic status and body shape, excluding obligation information. Correlation ID is unique per HTTP request. Example:

```json
{
  "type":"https://anvaya.example/problems/invalid-payment-link","title":"Payment link unavailable",
  "status":404,"code":"INVALID_PAYMENT_LINK","detail":"This payment link is invalid or no longer available.",
  "requestId":"686f2f57-24dc-4359-9c3c-2815ba313121"
}
```

### 3.3 Trusted simulation and runnable demonstration

At fresh initiation, the server chooses the planned outcome and scheduling delay, creates the distinct attempt, stable UUID result identity and exactly one READY work instruction atomically. Use the approved persisted deterministic work, not browser data, to drive asynchronous result processing. Payers may submit only expected latest attempt number, never an authoritative amount, outcome, result ID, payment reference, acceptance time or delay. Unknown command fields are rejected. The simulator invokes a trusted in-process financial interface; no externally callable arbitrary-result or scenario-control API.

For normal demonstrations, configure an isolated demo profile at startup with server-controlled, fictional seeded participants/collections/obligations. Provide separate preconfigured obligations for success on attempt 1 and failure on attempt 1 followed by success on attempt 2 (optionally delayed/timeout fixtures for testing). Derive the configured outcome deterministically from trusted fixture identity and allocated attempt number, then persist it once with the attempt/work before returning 202. The collector can share demo links normally and the payer follows the ordinary interface; successful and failed/retry demonstrations require no manual database edits or application restarts between scenarios. Engineering foundation/implementation will define fixture setup and server-side configuration; this design introduces no additional product endpoints, real-money integration or new domain tables. Conflicting and duplicate delivery scenarios use isolated test fixtures, not untrusted inputs. The same business eligibility, locking and timeout rules apply in demo mode.

## 4. Financial idempotency and concurrency

Use approved ARCH-002 §7 protocols in READ COMMITTED, with fresh statements after locks. Global lock order is source group → collection cycle → selected participants (ascending IDs) → obligation → exact link → attempt → payment → audit inserts. Skip unused resources. Preliminary unlocked discovery supplies candidate IDs only. Use FOR UPDATE for mutations and FOR SHARE for final checks that must serialize against mutations where appropriate. No external calls while financial locks are held. Queue claims commit before acquiring business locks.

| Operation or race | Contract and recovery |
|---|---|
| Repeated/concurrent activation | 200 original issuance with `replayed: true`; exact-set issuance and initial links created once. |
| Draft edit/version mismatch | 409 `STALE_DRAFT_VERSION`; refresh. Activated edits return `COLLECTION_ACTIVATED`. |
| Stale preview or selected member removed | 409 `STALE_DRAFT_VERSION` or `ROSTER_CHANGED`; review updated selection and terms. Empty selection 422 `EMPTY_PARTICIPANT_SELECTION`. |
| Repeated guest initiation | Lock obligation, exact link, pending attempt; check digest and revocation, resolve expiry, check payable state. Eligible pending reuse returns 200 without changing deadline. New eligible attempt plus work returns 202. Expected latest failed number required for retry. |
| Matching manual UUID replay | 200 original payment with current reversal state; bypass fresh eligibility rejection for matching original request. |
| Conflicting manual UUID reuse | 409 `MANUAL_REQUEST_CONFLICT`, including across owned obligations and after reversal. |
| Duplicate active normalized UPI reference | 409 `DUPLICATE_UPI_REFERENCE` scoped to collector. Reversal releases reference on commit; a fresh intentional record may reuse it. |
| Payment/cancellation race | Shared obligation lock. Payment wins → 409 `ALREADY_PAID` for cancellation. Cancellation wins → 409 `OBLIGATION_CANCELLED` for manual confirmation; simulated result follows failure/timeout audit rules. Pending attempt alone does not reserve obligation. |
| Reversal | 200 reversed payment. Repeated reversal → 409 `PAYMENT_ALREADY_REVERSED`; simulated record → 409 `PAYMENT_NOT_REVERSIBLE`. |
| Repeated cancellation | 409 `OBLIGATION_CANCELLED`; preserve original reason, actor and timestamp. |
| Exact-link revocation | 200 original revoked metadata on replay; does not change predecessor or successor. |
| Regeneration race | One successor wins with 201; stale submitted predecessor → 409 `STALE_PAYMENT_LINK`. If response lost, fetch latest link; no automatic second regeneration. |
| Reminder copy | Lock obligation and exact reviewed link, check current state. Ineligible → 409 `OBLIGATION_NOT_PAYABLE`, replaced → `STALE_PAYMENT_LINK`, revoked/unavailable → `PAYMENT_LINK_NOT_VALID`. |

### 4.1 Durable manual payment identity and uncertain outcomes

Generate `manualRequestId` once for each intentional collector confirmation before first submission. Retain that UUID and original canonical details across technical retries of the same logical request. Disable duplicate submit controls while pending. Compare collector, selected obligation, amount, channel, entered date and normalized optional UPI reference against immutable original details. Access to the submitted obligation is checked before any replay response. Under obligation lock, find owner-scoped request identity before fresh payable eligibility checks. Matching returns original payment and current reversal status even if the obligation was subsequently paid, cancelled or reversed. Conflicting reuse deterministically returns 409 `MANUAL_REQUEST_CONFLICT`. Reversed record's identity remains reserved. New intentional re-recording after reversal requires a new UUID and valid current eligibility.

Cross-obligation UUID collisions may race under different locks. The approved unique index `uq_manual_request` arbitrates; roll back before performing a fresh scoped lookup and comparing the winner's original fields. Likewise, the approved active reference unique index arbitrates across obligations. Translate named database exceptions after rollback; never continue an aborted transaction.

For timeouts, dropped responses, ambiguous network failures or `COMMAND_OUTCOME_UNKNOWN`, keep the original UUID and exact submitted details available for safe replay where possible. If a reload or other interruption loses the original identity, retrieve the obligation's payment history (including reversed records) and current status, reconcile receipt details and require an explicit collector decision before another intentional confirmation. If history cannot establish completion unambiguously, present the uncertainty and let the collector review. Never automatically issue a fresh payment command after reload or ambiguous failure. Ordinary create operations without a durable identity similarly require state review before a new create. Reversal response loss is recovered by reading the original payment, cancellation by reading the obligation, activation by its supported replay, regeneration by latest-link retrieval and guest initiation by current guest retrieval or supported pending reuse.

### 4.2 Protected results and infrastructure failures

Persist attempt and work atomically. Claim in a short separate queue transaction (approved SKIP LOCKED, lease, claim ownership and bounded retries). The worker submits the original persisted attempt, result identity and planned outcome; obtain obligation then original attempt locks, fresh state/history and database decision time. Distinguish duplicate, conflicting, late and first deliveries according to ARCH-002 §7.4 precedence. Terminal attempts preserve original outcome and append audit occurrence. Pending at/after deadline fails TIMEOUT. Prior to deadline, trusted failure finalizes failure; success creates at most one active accepted full payment if eligible, otherwise resolves with ALREADY_PAID or OBLIGATION_CANCELLED. A still-pending attempt may succeed after intervening manual confirmation and valid reversal before its original deadline (DD-007). Cancellation blocks fulfillment. Late results for old attempts cannot fulfill a retry. Commit attempt, payment and occurrence in one transaction; acknowledge work after business commit guarded by current claim token/lease. Redelivery after a crash preserves the business effect and records the occurrence. Timeout sweep and on-access checks use the same lock/deadline logic. Operational exhaustion does not extend the business deadline.

Database partial unique indexes, association FKs, immutable activated-term safeguard and channel-shape constraints remain final integrity safeguards. On deadlock/serialization/temporary lock failure, roll back, use bounded fresh transactions (initially up to three immediate attempts with jitter) and revalidate ownership, state and time. Known successful commit is success; deterministic domain conflicts return stable 409 or 422. Temporary unavailable service or established rollback returns 503 `TEMPORARY_FAILURE`; uncertain unsafe command completion returns 503 `COMMAND_OUTCOME_UNKNOWN`. Do not declare a payment failure based on an HTTP or worker infrastructure error. Only recorded terminal processing/timeout determines the attempt outcome.

## 5. Authentication and browser security

### 5.1 Identity and password handling

Use canonical case-insensitive email identity for registration and login (DD-009). Initial supported syntax is conventional ASCII dot-atom local part with a valid DNS-form domain, including ASCII punycode. Reject quoted local parts, domain literals and Unicode local parts. Trim defined surrounding whitespace, validate supported syntax (including valid dot placement, domain labels and address length), lowercase both parts with `Locale.ROOT`, and compare canonical values using the approved deterministic database uniqueness constraint. Preserve plus tags and dots. Registration validates syntax; email ownership verification and account recovery are deferred as approved. Duplicate registration returns 409 `EMAIL_ALREADY_REGISTERED` using a safe message; the rejection has limited email existence disclosure. Concurrency relies on database uniqueness with fresh error translation after rollback. Login uses identical canonicalization and generic invalid credentials for unknown identity or wrong password, with equivalent adaptive verification work (dummy hash when needed).

Use Spring Security `PasswordEncoder` and versioned `DelegatingPasswordEncoder` configuration with Argon2id. Choose salt and work parameters using the standard library and benchmark on the deployment host (time and memory costs; bounded concurrent hashing). Spring Security's built-in Argon2 encoder requires Bouncy Castle. Upgrade stored parameters on successful authentication where appropriate. No recoverable passwords. [Spring Security password storage](https://docs.spring.io/spring-security/reference/features/authentication/password-storage.html)

Password policy: 15–128 Unicode code points after consistent NFC normalization, allow passphrases, spaces and Unicode, permit password manager autofill and pasting. Reject common, expected and compromised passwords using a maintained local password blocklist checked on registration; never transmit passwords or derived password data to external services for this check. Preserve meaningful whitespace and verify the complete password. Avoid mandatory composition rules or routine periodic changes. [NIST SP 800-63B-4 password guidance](https://pages.nist.gov/800-63-4/sp800-63b.html)

### 5.2 Session establishment and expiry

Use Spring Security server-side `HttpSession` in the single-instance Spring Boot deployment. No JWT, external identity provider or custom session table. The public `/auth/csrf` bootstrap may establish an anonymous session, solely for CSRF protection. On successful sign-in authenticate through Spring Security, change the session ID using its session fixation protection, establish the authenticated collector principal from the canonical account, persist the security context in the configured session repository, clear obsolete CSRF token and return account plus cookie. A custom JSON authentication filter must invoke the configured session authentication strategy and explicitly save the security context where the selected framework version requires it. Verify old session ID cannot access the authenticated state. [Spring Security session management](https://docs.spring.io/spring-security/reference/servlet/authentication/session-management.html)

| Cookie and session setting | Local HTTP development | Deployed HTTPS |
|---|---|---|
| Name | `ANVAYA_SESSION` | `__Host-ANVAYA_SESSION` |
| HttpOnly | true | true |
| Secure | false (isolated localhost profile only; prefer local HTTPS when available) | true |
| SameSite | Lax | Lax |
| Domain | Omitted | Omitted (host only) |
| Path | `/` | `/` |
| Lifetime | Session cookie | Session cookie |
| URL-based session tracking | Disabled | Disabled |
| Inactivity expiry | 30 minutes | 30 minutes |
| Absolute authenticated-session lifetime | 12 hours | 12 hours |

Enforce absolute lifetime server-side from authentication time, in addition to container inactivity expiration. No remember-me cookie. Configure trusted proxy HTTPS forwarding so Secure cookies and HSTS function correctly behind TLS termination; trust forwarded headers only from the authorized reverse proxy. Spring Boot supplies explicit SameSite configuration. [Spring Boot servlet documentation](https://docs.spring.io/spring-boot/reference/web/servlet.html)

`POST /auth/sign-out` with authenticated session and CSRF uses Spring Security logout handlers to invalidate session, clear security context and CSRF token and expire the matching cookie. Return 204. Clear frontend in-memory collector data, reminder text and share URLs. Restart may expire in-memory collector sessions; reauthentication recovers persistent domain state. A request authorized before logout may already be executing. Subsequent access with invalidated/expired session is denied. [Spring Security logout](https://docs.spring.io/spring-security/reference/servlet/authentication/logout.html)

### 5.3 CSRF, guest security separation and CORS

Use session-backed `HttpSessionCsrfTokenRepository`; obtain token from `GET /auth/csrf`, submit `X-CSRF-TOKEN` with session cookie for registration, sign-in, sign-out and every unsafe collector operation. Refresh token from bootstrap after authentication and logout; preserve Spring Security's configured encoding, request-resolution and BREACH protections. Do not put the token in a URL. OpenAPI models `SessionCookie` and `CsrfHeader` as AND requirements on unsafe collector/bootstrap commands. Authentication failure handlers and access-denied handlers emit the same structured JSON errors as the application, including 401 for expired collector sessions and 403 for invalid CSRF on bootstrap or authenticated mutations. [Spring Security CSRF](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html)

Define a narrowly matched guest security filter chain (exact GET `/api/v1/guest/payment-request` and POST `/api/v1/guest/payment-request/attempts`) that uses the explicit capability, no session-backed security context (stateless behavior for those operations), no authenticated collector session creation or reuse, and no session-based CSRF requirement. Exempt only those two exact capability-authorized endpoints from the session CSRF mechanism. Do not broadly disable CSRF. The guest page must not invoke `/auth/csrf` or collector authentication as part of its initialization. Ignore session cookies even if a collector is signed in and opens a private guest link in the same browser. No attempt can be authorized by a collector cookie alone. Public shell relies on normal header protections. The guest API authenticates the exact header on every request and checks same-origin browser requests and required command content type. Explicit method/path security matching denies all unrecognized API operations by default.

React and backend use the same origin, with Vite `/api` proxy in development. Enforce a same-origin browser policy and validate Origin on browser mutations (reject foreign origins and null/untrusted origin; when Origin is absent, use same-origin Fetch Metadata or a validated same-origin Referer where available, rejecting unsafe browser requests when origin cannot be established. Since the app sets no-referrer, test the expected Fetch Metadata/Origin behavior in supported browsers). Do not enable permissive CORS or credentialed wildcard origins. Reject cross-origin preflights for unapproved origins. If a future separately hosted development client requires CORS, require an explicit local allowlist and process preflight before security matching. [Spring Security CORS](https://docs.spring.io/spring-security/reference/servlet/integrations/cors.html)

### 5.4 Bounded rate limits and operational controls

Initial configurable policies, not measured production limits:

| Operation | Initial configurable threshold |
|---|---|
| Failed sign-in | 5 per canonical email per 15 min plus 30 attempts per trusted client IP per 15 min |
| Registration | 5 per IP per hour |
| Auth and CSRF bootstrap | 60 per IP per minute |
| Guest request retrieval | 60 per valid link per minute plus separate IP budget |
| Creation of new simulated attempts | 5 per obligation per minute |
| Manual confirmation, reversal, cancellation | 30 commands per collector per minute |
| Link regeneration | 5 per obligation per minute |
| General collector API | 120 per collector per minute |

Use bounded expiring in-process limit counters, bounded concurrent password hashing/work, and reverse-proxy admission limits for the single instance. Apply per-IP/global limits before lookup, per-collector or capability scope after authentication; keep counter keys in protected memory and avoid raw credentials/PII in metrics or logs. Derive IP only from trusted proxy information. Bound counter cardinality and expiry, with safe admission handling when capacity is reached; prevent unlimited growth from attacker-supplied identities. Return 429 and `Retry-After`. Temporary throttling avoids permanent account lockout. Pending attempt reuse is subject to the ordinary request-volume limit and consumes no new-attempt allocation. Ensure a retry is counted as new attempt only when eligible for creation; rate rejection never changes prior attempt, deadline or payment history. Counters may reset on restart and are initially local to the single host. Evaluate thresholds with workload/failure tests and tune from evidence. No Redis or additional infrastructure in P0.

## 6. Authorization and tenant isolation

| Operation | Collector session | Guest capability | Trusted internal worker |
|---|---|---|---|
| Participant/group/collection management and reporting | Owned records | Denied | Denied |
| Obligation detail including private history | Owned records | Minimal single request only through guest API | Internal processing scope only |
| Guest attempt initiation | Through valid guest credential as any guest | One authorized payable obligation | Denied |
| Accept simulation result / claim, acknowledge work | Denied | Denied | Internal interface with original persisted work/attempt scope |
| Timeout resolution | Authorized targeted on-access resolution | Credential-scoped on-access resolution | Expiry sweep |
| Manual confirmation, reversal, cancellation | Owned obligation/payment only | Denied | Denied |
| Retrieve, revoke, regenerate links | Owned exact link and obligation | Denied | No user link-management action |
| Prepare and authorize reminder copying | Owned eligible obligation/current link | Denied | Denied |

Derive collector ID from authenticated server principal; every owned query uses it as a parameter. A request-supplied `collectorId` cannot grant authority. For nested operations verify full scope, e.g. payment ID belongs to the authenticated collector AND the path obligation; attempt/delivery/link scope similarly includes the path obligation and exact child. Group membership checks both resources and their association; selection checks current owned membership. A same-owner child under an unrelated owned parent returns generic 404 along with nonexistent, guessed and other-collector IDs. List, history, aggregate, conflicting reference check and link recovery are owner-scoped. Composite foreign keys and unique constraints from ARCH-002 preserve association integrity; scoped authorization is still mandatory for reads and writes. A known database ID is identification only. Database RLS remains deferred unless explicitly needed by the approved isolation strategy.

```sql
SELECT * FROM payment_record
WHERE collector_id = :authenticated_collector
  AND obligation_id = :obligation_id
  AND id = :payment_id;
```

For guest requests, use only the exact token digest to discover candidate link/obligation and revalidate under the approved lock order. A valid capability authorizes retrieval and eligible initiation for that one obligation. It never confers collector privileges. A forwarded valid link can be used by its recipient and cannot prove payer identity. A revoked token yields generic 404 after commit. A response already authorized and in transit cannot be revoked retroactively. Trusted background work invokes internal typed module interfaces carrying original persisted attempt identity; the financial module is the authority over acceptance, not the worker's claim or browser session.

## 7. Private credential cryptography and key management

### 7.1 Token, digest and envelope

Generate 32 bytes using Java `SecureRandom`; encode as canonical Base64URL without padding (43 characters). Require exact decoded length, canonical re-encoding and one Authorization header before lookup. Hash raw token bytes with SHA-256 for the 32-byte unique `token_digest`. Random 256-bit credentials resist guessing; collisions trigger a bounded fresh generation/transaction as specified in ARCH-002. Keep recoverable encrypted token only for an active link to support authorized redisplay/copy.

Use Java Cryptography Architecture `AES/GCM/NoPadding`, AES-256 key, full 128-bit authentication tag and fresh random 96-bit nonce for every encryption (including rotation). Never reuse a key/nonce pair. Store version, nonce, ciphertext and tag inside `token_ciphertext` with separate `encryption_key_id`. Bind associated authenticated data to stable envelope purpose/version, key ID, collector ID, obligation ID and token digest using a deterministic unambiguous encoding (fixed-width IDs/digest and length-delimited metadata). These facts are available before the link row's generated identity. Verify authentication tag and recovered token digest before returning a share URL. Failure returns safe 503 `LINK_CREDENTIAL_UNAVAILABLE` to authorized management operations, without token material. Guest digest lookup remains independent of recoverable encryption. [Java 21 Cipher documentation](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/javax/crypto/Cipher.html)

Use standard library primitives, no custom encryption algorithms. Use conservative per-key random nonce usage limits and scheduled operator rotation, allowing for re-encryption and restarts. Track key usage conservatively through operational issuance/rotation bounds; avoid exceeding a documented per-key encryption budget (e.g. at most 2^20 encryptions, reviewed during engineering foundation). Configure keys separately per environment and use a new key for encryption after uncertain restoration. No credential or encryption-key value in Git, database key records, frontend bundles, container images, errors or logs.

### 7.2 Active and previous keys, operator rotation

Maintain a protected operator-managed keyring with stable nonsecret key IDs, one active encryption key for new envelopes and previous keys for authorized recovery of existing envelopes. Provision read-only protected secret files or deployment secrets; do not add a public/internal HTTP key-administration interface or automated rotation platform for MVP. Document the operational procedure:

1. Provision fresh independently generated key with distinct ID; verify all existing active-envelope key IDs are available and protect their historical copies.
2. Deploy configuration that includes active and previous keys, with the new key active for issuance. Fail safely if a required key/envelope is invalid; alert without sensitive details. Ordinary password and guest digest verification are independent of decryption-key use.
3. Run controlled operator-only maintenance through the link module, in bounded transactions. Discover currently valid candidate links, acquire the normal obligation/exact-link locks, recheck validity and current envelope, decrypt using the referenced previous key, verify digest, encrypt using the new active key and fresh nonce, commit encrypted envelope and key ID together. Skip revoked rows and already current envelopes. A concurrent revoke clears recoverable material; a concurrent replacement is independently issued under the active key. Never decrypt revoked rows or revive credentials.
4. Inspect safe counts of active envelopes by key ID and verify tested recovery with the new key. Ordinary rotation preserves original token and digest so existing valid share URLs still work. Safely resume interrupted re-encryption using existing valid key IDs and fresh nonces.
5. Retire previous keys only once active envelopes no longer depend on them and retained backups/recovery needs have been addressed. Restrict old-key and backup access independently; avoid retaining inaccessible secret versions indefinitely.

Lost key can prevent redisplay of valid credentials; owner can revoke or regenerate eligible links using a new provisioned key. Rotation implementation and secret provisioning are engineering tasks, not new APIs. Rate limits and encryption budgets are configurable policies to be validated.

### 7.3 Revocation and recovery

Atomic revocation sets `revoked_at` using authoritative timestamp and `revoked_by` from authenticated owner; clears `token_ciphertext`, `encryption_key_id` and recoverable envelope metadata. Keep digest, owner, obligation ID, link ID and immutable predecessor lineage. Regeneration uses latest expected link under obligation-first locks to revoke/clear old current envelope if valid and insert one independently generated successor. A separately revoked latest endpoint can be predecessor for eligible regeneration. Rollback preserves prior valid link. Revocation and guest initiation/status use the same lock discipline. Initiation winning first retains stable attempt and original deadline; revocation winning first denies old credential without disclosure. Valid replacement sees original attempt and its recorded outcome. No reactivation of a revoked credential.

Database MVCC, WAL and retained backups may hold older ciphertext even after logical removal. Limit data/backup access, encrypt at rest where deployed, manage key lifecycle with backup retention. Backup recovery is P1; do not claim implementation. A stale database restore can resurrect previously revoked digest validity even if old encryption keys are retired. Keep guest access and credential redisplay disabled until validity is established by recovered authoritative revocations or owner-authorized revocation of potentially resurrected credentials, regenerating eligible requests as needed before re-enabling affected access. Preserve audit actor integrity; avoid falsely attributing operator actions to a collector. Ordinary restart uses committed current state.

### 7.4 Redaction and client handling

Redact passwords/hashes, Authorization (including `PaymentLink`), Cookie, Set-Cookie, CSRF values, raw share URLs, token digests and envelopes, keys, participant contacts and sensitive financial details from application and reverse-proxy HTTP access logs, tracing, exception output, metrics labels and diagnostic/operational logs. Disable sensitive request/response body capture; avoid URL query credentials. Use route templates, request ID, sanitized reason categories, duration and authorized internal IDs only where needed. Scrub headers prior to production telemetry and protect operational access. A share URL return to an authorized collector is confidential; keep it in memory only and clear on logout/navigation/account change. Guest token handling follows §3.1. Inspect telemetry and proxy configuration as part of security acceptance.

## 8. Threats, response controls and operational boundaries

| Threat | Controls | Residual trade-off |
|---|---|---|
| Credential guessing | 256-bit random capability, adaptive password hashing, generic failures, throttling | Stolen valid credentials can be used until invalidated. |
| Session theft/fixation | HTTPS, HttpOnly Secure host cookie, SameSite, fixation rotation, session expiry/logout, CSP | A stolen live session carries collector authority until invalidated. |
| Cross-collector IDOR | Owner-scoped queries, exact nested associations, composite FKs and negative tests | Application query authorization must be consistently maintained. |
| Link leakage/enumeration | Fragment/header, no-store, redaction, minimal payer projection, digest lookup, immediate revocation | Forwarded valid link grants limited capability; fragment removal requires reopening original link after reload. |
| CSRF | Session-backed tokens on unsafe collector/account commands, SameSite, exact guest capability chain and origin checks | A compromised same-origin script can operate within origin. |
| XSS | React text escaping, no unsafe HTML, CSP, strict output contexts and input/length checks | Trusted-origin compromise remains a significant risk. |
| SQL injection | Parameterized JPA/SQL, typed input and allowlisted filters | Critical custom SQL requires review. |
| Replay/duplicate payment | Durable UUID, pending reuse, expected retry number, reviewed versions, locked state, unique indexes | Ordinary non-idempotent create requires state review after ambiguity. |
| Forged simulation results | Persisted server-selected work and private module interface, no public result input | Compromised trusted server can affect simulated outcomes. |
| Unauthorized manual recording | Collector session and CSRF, ownership, full amount, actor and durable correction history | Collector independently verifies external receipt; optional references cannot prove actual transfer. |
| Sensitive log/error exposure | Sensitive header/body redaction, safe errors, restricted telemetry, protected backups | External messages, clipboard and protected historical copies require custody. |
| Excessive traffic and simulation volume | Bounded requests, pagination, rate limits, hash concurrency, queue budgets/monitoring | Single-instance capacity and availability limits remain. |

Deployed production response headers include TLS-only `Strict-Transport-Security: max-age=31536000`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY` and CSP. Use a tested production build policy such as:

```http
Content-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'
Cache-Control: no-store
```

Use self-hosted bundled assets and test CSP compatibility before rollout. No unsafe HTML rendering of names, reference strings or reminder text. Sensitive collector/guest API responses, all API errors and payer shell use no-store; public versioned static assets use ordinary immutable caching. Local HTTP development uses profile-appropriate headers and never serves as deployed production configuration. Keep service-worker caching of sensitive routes disabled.

Protect Actuator health/readiness and necessary metrics on private management interface or protected network, with minimal health details. Expose only necessary operations; disable public environment, configuration, heap dumps, logger mutation and other privileged endpoints. Custom Spring security chains require explicit Actuator security rules; auto-configuration can back off. [Spring Boot Actuator endpoints](https://docs.spring.io/spring-boot/reference/actuator/endpoints.html)

Separate runtime and migration DB privileges, private database access, controlled telemetry and key access. Monitor HTTP latency/error categories, rate limiting, queue depth and age, claim recovery/exhaustion, late/duplicate/conflicting dispositions, lock waits/deadlocks and integrity diagnostics. Preserve financial audit in PostgreSQL, according to ARCH-002; operational logs supplement business history. No arbitrary legal retention durations introduced. Single-host outage, lack of independent external payment verification and valid forwarded links remain approved MVP limitations.

## 9. Critical sequence diagrams

### 9.1 Collector login and owned resource access

```mermaid
sequenceDiagram
    actor C as Collector
    participant B as React
    participant S as Spring Security
    participant A as Application
    participant D as PostgreSQL
    C->>B: Open sign-in
    B->>S: GET /auth/csrf
    S-->>B: Anonymous session and CSRF token
    B->>S: POST /auth/sign-in with CSRF and credentials
    S->>D: Locate canonical email
    D-->>S: Account and password hash
    S->>S: Verify password, rotate ID, save security context
    S-->>B: Account and authenticated cookie
    B->>S: GET /auth/csrf
    S-->>B: Fresh token
    B->>S: GET /collections with session
    S->>A: Authenticated collector principal
    A->>D: Query scoped to principal collector ID
    D-->>A: Owned records
    A-->>B: Collection page
```

### 9.2 Collection activation and link issuance

```mermaid
sequenceDiagram
    actor C as Collector
    participant A as Collection application
    participant D as PostgreSQL
    participant L as Payment links
    C->>A: GET collection preview
    A-->>C: Exact selection, terms and draft version
    C->>A: Activate reviewed version
    A->>D: Lock group then cycle
    alt Already activated
        D-->>A: Original issuance facts
        A-->>C: 200 replayed activation
    else Draft
        A->>D: Recheck version and current membership
        A->>D: Lock selected participants in ID order
        A->>D: Insert obligations and issued names
        A->>L: Generate initial credentials
        L->>D: Insert digest and encrypted envelope per link
        A->>D: Verify exact issuance and activate
        A->>D: Commit
        A-->>C: 200 activated collection
    end
```

### 9.3 Guest initiation, asynchronous processing and polling

```mermaid
sequenceDiagram
    actor P as Payer
    participant B as React guest page
    participant A as Payment application
    participant D as PostgreSQL
    participant W as Simulation worker
    P->>B: Open private link
    B->>B: Extract fragment, remove it, keep token in memory
    B->>A: GET guest request with PaymentLink header
    A->>D: Validate exact scoped link and resolve timeout if due
    A-->>B: Current obligation and latest attempt
    B->>A: POST attempt with expected latest number
    A->>D: Lock obligation, exact link, pending attempt
    A->>D: Recheck capability, expiry and eligibility
    alt Eligible unresolved pending attempt exists
        A-->>B: 200 same attempt and original deadline
    else New eligible initial attempt or deliberate retry
        A->>D: Insert attempt and stable simulation work
        A->>D: Commit
        A-->>B: 202 pending attempt
    end
    Note over B,W: Browser may close; worker continues
    W->>D: Claim ready work and commit claim
    W->>A: Internal delivery of original persisted result
    A->>D: Lock original obligation and attempt
    A->>D: Recheck eligibility, history and wall-clock deadline
    A->>D: Commit outcome, applicable payment and occurrence
    W->>D: Acknowledge with current claim ownership
    P->>B: Reopen valid original or replacement link
    B->>A: GET guest request with PaymentLink header
    A->>D: Validate and resolve expiry if necessary
    A-->>B: Current recorded status and outcome
```

### 9.4 Manual confirmation with request identity

```mermaid
sequenceDiagram
    actor C as Collector
    participant B as React
    participant A as Payment application
    participant D as PostgreSQL
    C->>B: Confirm external receipt
    B->>B: Generate stable manual request UUID
    B->>A: Confirm amount, channel, date, reference, UUID
    A->>D: Lock owned obligation
    A->>D: Lookup collector-scoped manual request UUID
    alt Matching prior request
        D-->>A: Original payment with current reversal state
        A-->>B: 200 replayed record
    else Conflicting reuse
        A-->>B: 409 MANUAL_REQUEST_CONFLICT
    else New request
        A->>D: Check eligibility, amount and normalized reference
        A->>D: Insert unique record, commit
        A-->>B: 201 created payment
    end
    Note over B,D: Uncertain response: reuse UUID or reconcile history before any fresh command
```

For a uniqueness collision, roll back first, then look up the winning scoped request in a fresh transaction and classify it. A repeat after reversal cannot create a new payment.

### 9.5 Link revocation and regeneration

```mermaid
sequenceDiagram
    actor C as Collector
    participant A as Link application
    participant D as PostgreSQL
    C->>A: Revoke or regenerate exact link
    A->>D: Lock owned obligation then exact link
    A->>D: Recheck scope and lineage
    alt Revoke
        A->>D: Revoke and clear recoverable material if active
        A->>D: Commit
        A-->>C: 200 revoked metadata
    else Regenerate latest eligible endpoint
        A->>D: Recheck unpaid and uncancelled
        A->>D: Revoke predecessor if active
        A->>A: Generate distinct opaque token and AEAD envelope
        A->>D: Insert successor, commit
        A-->>C: 201 replacement share URL
    else Stale or ineligible
        A-->>C: 409 conflict
    end
```

### 9.6 Reminder preparation and final check

```mermaid
sequenceDiagram
    actor C as Collector
    participant B as React
    participant A as Reminder application
    participant D as PostgreSQL
    C->>B: Prepare reminder
    B->>A: POST reminder/prepare
    A->>D: Lock obligation and current exact link
    A->>D: Recheck unpaid, uncancelled, valid link
    A-->>B: Preview and link ID
    C->>B: Copy
    B->>A: POST reminder/authorize-copy with reviewed link ID
    A->>D: Recheck obligation and exact link under locks
    alt Ineligible or link revoked/replaced
        A-->>B: 409 conflict
        B-->>C: Refresh or prepare again
    else Eligible
        A-->>B: Fresh text and validation time
        B->>B: Attempt clipboard write
        alt Clipboard write succeeds
            B-->>C: Copied
        else Clipboard unavailable or denied
            B-->>C: Selectable text and user-initiated copy instructions
        end
    end
```

## 10. Planned API and security validation

Use unit/contract validation, Spring Security integration tests and MockMvc, real PostgreSQL/Testcontainers with independent transaction barriers and fault injection, and Playwright for browser behavior. All scenarios below are planned acceptance work; no application, concurrency, security or performance test results are claimed. Execute the full approved REQ-001 P0 suite and all 46 ARCH-002 DB scenarios in addition to API checks. Use isolated fictional data.

| ID | Planned scenario and expected assertion | Traceability |
|---|---|---|
| API-001 | Concurrent canonical email registration creates one account, deterministic duplicate rejection; Unicode syntax and password limits/local blocklist validated | FR-001, DB-001 |
| API-002 | Sign-in rotates ID, persists context; old session ID cannot access owned data; unknown email and bad password give same safe error | FR-002, NFR-004 |
| API-003 | Sign-out clears cookie/context/token; idle and absolute expiry deny subsequent access and reauthentication restores persisted state | FR-002–003, NFR-004, NFR-012 |
| API-004 | Missing/invalid/stale CSRF and foreign origin reject unsafe account/collector mutations; refresh after login/logout succeeds | NFR-001, NFR-004 |
| API-005 | Guest capability without cookies works; authenticated collector opens guest link in same browser, cookie ignored and no guest-established or altered collector session. Collector cookie alone cannot authorize guest and token cannot authorize collector; exact CSRF exemption only | FR-018–020, NFR-001–004 |
| API-006 | Two collectors cannot read/modify each other's lists, records, links, reports, audit or reference lookup | NFR-002, DB-032–033 |
| API-007 | Owned child under wrong owned parent, unowned selection/membership, guessed IDs yield concealed 404 for inaccessible resources | NFR-002, DB-032–033 |
| API-008 | Idempotent add/remove membership preserves old cycle and issued names | FR-005–008, FR-014, DB-002, DB-005–006, DB-041 |
| API-009 | Invalid, missing, manipulated and revoked tokens produce same generic 404, no disclosure; paid/cancelled valid link shows status but blocks initiation | FR-018–022, NFR-003, DB-024, DB-040 |
| API-010 | BIGINT IDs/paise above JS safe integer round-trip exactly; numeric JSON, leading zeros, fractions and overflow rejected | DB-038 |
| API-011 | Preview multiplication/sum beyond individual BIGINT remains exact; no independent counters | FR-015, FR-036, DB-034, DB-038 |
| API-012 | Stale edit/review, removed selected member, empty roster fail without issuance; preview refresh retains saved selection | FR-013–015, FR-057, DB-007 |
| API-013 | Concurrent and interrupted activation return original issuance or rollback entirely | FR-013, DB-003–004 |
| API-014 | Concurrent initiation returns same pending attempt, time and deadline; one attempt/work | FR-024, DB-008 |
| API-015 | Delayed duplicate after failure cannot silently create retry; expected latest failure can start one new attempt | FR-024–027, DB-023 |
| API-016 | Browser closure/reopening, deadline equality, results waiting across deadline and restart correctly recover terminal/pending state | FR-025–027, DB-021–023, DB-039 |
| API-017 | Guest-supplied amount, result, reference, timestamp and unknown fields rejected before financial mutation | FR-026, NFR-006 |
| API-018 | Public HTTP cannot invoke result processor, internal simulation work or scenario control; configured demo shows success, failure and success on retry without restart or manual DB edit | FR-024–028, FR-059–060 |
| API-019 | Concurrent matching manual UUID replay creates one record; result is 201 then 200 | FR-029–032, DB-043 |
| API-020 | Matching replay after reversal returns original REVERSED payment, no re-creation even when obligation currently paid/cancelled | FR-046–048, DB-043 |
| API-021 | Conflicting UUID reuse across details/obligations (including reversed) deterministic 409; another collector independent | NFR-002, NFR-006, DB-044 |
| API-022 | Exact Unicode trim, case, blank, reference uniqueness/reuse and channel constraints; both orders of reversal/reuse tested | FR-045, DB-015–019, DB-038 |
| API-023 | Missing reason rejected; second reversal and simulated reversal rejected; preserve original fields | FR-046–047, DB-020 |
| API-024 | Both winning orders of payment/cancellation, simulated/manual race and pending success after valid reversal preserve one active payment and history | FR-044, FR-058, DB-011–014, DB-042 |
| API-025 | Repeated, late, conflicting and rejected delivery classifications/dispositions preserve terminal states and audit | FR-043, FR-060, DB-009–010, DB-023, DB-045 |
| API-026 | Initiation/revocation in both orders, pending processing and replacement visibility preserve original attempt/deadline | FR-022, DB-024–025 |
| API-027 | Concurrent regeneration produces one successor and stale predecessor conflict; cleared credential fields rollback atomically | FR-022, DB-026, DB-046 |
| API-028 | Final reminder check blocks payment, cancellation, revocation/replacement; clipboard denial displays selectable text and no false success; further app copy rechecks | FR-050–053, DB-027 |
| API-029 | Reconciliation/status filtering, IST day boundary and N/A display match approved examples and coherent snapshots | FR-035–040, FR-048, DB-034–036 |
| API-030 | Payer projection and app/proxy logs/traces/errors exclude contacts, credentials, other records and private fields; no-store and referrer protections | NFR-003–005, DB-040 |
| API-031 | Configured rate limits return 429/Retry-After; bounded counters and IP handling resist cardinality attack; no partial financial transitions or deadline reset | NFR-006, NFR-008 |
| API-032 | Durable claim/ack failure, lease recovery and exhaustion preserve business facts and deadline, duplicate occurrence remains traceable | FR-059, NFR-012, DB-028–031 |
| API-033 | Active/previous key recovery and interrupted rotation preserve digest and link validity; altered ciphertext or AAD fails; missing key safe error; revoked material never decrypted | NFR-004, DB-046 |
| API-034 | CSP, no framing, no permissive CORS, exact origin checks, protected Actuator endpoints, HTTPS cookie flags/local profile | NFR-001, NFR-004 |
| API-035 | Fragment stripped before requests, memory-only token, browser storage/cookie/log inspection clean, reload without fragment gives reopen-original instruction; reopened link recovers record | FR-018–020, FR-025–027, NFR-003–005 |
| API-036 | Ambiguous manual command response reused UUID returns original; when UUID lost, UI reads history, requires explicit confirmation and issues no automatically new command | FR-029–032, FR-046–048, DB-043–044 |
| API-037 | Every route, request and response matches OpenAPI 3.1 including required security, status-specific safe problem codes, independent correlation IDs, unsupported media/body/field errors | NFR-001–007, NFR-009 |
| API-038 | Safe backup-recovery design prevents resurrected old digests from automatically restoring revoked link access; recovery remains P1 | FR-022, NFR-003, NFR-013, DB-046 |

Explicitly coordinate lock barriers in DB tests, use both winning orders, induce failure between insertion/claim/processing/ack and test uncertain HTTP response after commit. Verify financial state and audit atomically; do not repair inconsistencies silently. Browser tests exercise nine approved user journeys, responsive desktop/mobile, keyboard navigation, labeling and understandable statuses without color alone. Measure NFR-008 (at least 95% common interactive operations within two seconds with 100 participants, 12 cycles and five simultaneous users). Measure asynchronous latency separately. Test initial rate thresholds and security settings on the chosen deployment. No target has been measured in ARCH-003.

## 11. Approved API and security decisions

All nine decisions are approved with the final refinements. Preserve approved ADR-001–009, DD-001–010 and REQ-001 product decisions.

| ID | Alternatives | Approved choice and rationale | Trade-off |
|---|---|---|---|
| ASD-001 | JSON numeric BIGINT/paise or decimal strings | Decimal strings for entity IDs, versions and integer-paise values; exact sums and display rounding. Compatible with Java/TypeScript precision. | Explicit parsing/string formatting. |
| ASD-002 | Fragment/header, protected path, explicit header alone | Fragment shared URL plus explicit `PaymentLink` header; immediate strip, memory only, exact guest chain. Limits URL log exposure. | Reload requires original link; forwarded link retains limited capability. |
| ASD-003 | Blind retries, generic request registry or domain-specific concurrency | Reviewed draft versions, collector-scoped manual UUID including reversed rows, matching replay and exact predecessor conflict. Reuse existing facts/constraints. | UI must retain UUID or reconcile history; command-specific retry rules. |
| ASD-004 | Automatically retry after terminal failure or require reviewed latest attempt | Expected latest attempt number; reuse unresolved eligible pending attempt; deliberate retry of matching failed attempt. | Refresh on stale terminal state. |
| ASD-005 | Email case-sensitive/international syntax or canonical bounded ASCII; bcrypt or Argon2id | Canonical ASCII identity including punycode domain; Argon2id and 15–128 code point password policy/local blocklist. | Limited email syntax, adaptive hashing CPU/memory and tuning. |
| ASD-006 | Long-lived cookies, tokens or scoped server sessions | Secure host-only session cookie, SameSite Lax, 30-min idle, 12-hour absolute, session CSRF and exact separated guest authorization. | Reauthentication after expiry/restart; CSRF bootstrap. |
| ASD-007 | Hash-only tokens, signed self-contained links or recoverable opaque | 256-bit random tokens, SHA-256 digest, AES-256-GCM envelope, independent active/previous keyring; atomic revocation, controlled operator rotation. | Protected key custody, rotation and recovery coordination. |
| ASD-008 | Unbounded input or bounded validation | Documented 500-participant limit, field lengths, bounded pagination/body, future manual dates rejected. | Collector must select bounded subset for unusually large group; limits require workload confirmation. |
| ASD-009 | Unbounded volume, external rate-limit infrastructure or local controls | Configurable bounded in-process counters, proxy limits and new-attempt quotas. | Single-host local counters reset at restart; threshold evaluation needed. |

The finalization refinements specify same-browser guest separation, exact CSRF exemption, memory-only credential handling and refresh instruction, explicit uncertain manual command reconciliation, deterministic demo data and retry behavior, local password blocklist, operator-driven key rotation without an admin API, bounded configurable rate limits, secure local/production cookie profiles, clipboard fallback, and consistent 3.1 contract/errors. These refine implementation detail within the approved P0 scope.

## 12. Remaining implementation dependencies

- Engineering foundation — pin supported Java 21/Spring Boot/Spring Security/PostgreSQL versions and dependencies; establish build, migrations, integration tooling and CI; verify framework behaviors and explicit security chains against pinned versions.
- Implement controller DTOs and validation, OpenAPI contract enforcement, exact Unicode/date/amount parsing, session context/CSRF handlers, owner-scoped repositories, domain lock/transaction commands and durable simulation with approved schema.
- Configure deployment TLS, public origin and trusted proxy, local/demo startup fixtures and server-side deterministic simulation policy, protected password blocklist, active/previous key provisioning/rotation and operational redaction, CSP and management endpoint rules.
- Implement browser UX, safe manual-command recovery, capability-memory/reopen behavior and clipboard fallback. Establish operational bounded rate-limit and encryption-budget configuration and benchmark password hashing.
- Perform planned API, DB, browser, security, concurrency and performance tests and full P0 acceptance. Future recovery/backup procedures require P1 verification.

The architecture and [OpenAPI specification](openapi.yaml) are approved design artifacts. No code, executable migrations, infrastructure configuration, application tests or security-test results are delivered by ARCH-003.

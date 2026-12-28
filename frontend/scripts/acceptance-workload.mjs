// IMP-017. Run only against an isolated, freshly provisioned loopback application.
// Outputs aggregate timings and statuses only. Credentials and links stay in memory.
/* global fetch, AbortSignal, URL, console */
import process from 'node:process';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { performance } from 'node:perf_hooks';
import { setTimeout as pause } from 'node:timers/promises';

const origin = process.env.ANVAYA_WORKLOAD_ORIGIN ?? 'http://127.0.0.1:28090';
assert.match(origin, /^http:\/\/127\.0\.0\.1:\d+$/);
assert.equal(process.env.ANVAYA_WORKLOAD_ISOLATED, '1', 'Requires isolated fictional database');
const samples = [];
let cookie = '', csrf = '';
const account = { email: `workload-${randomUUID()}@example.test`, password: `Fictional workload ${randomUUID()}` };

async function request(method, path, expected, { body, token, operation } = {}) {
  const start = performance.now();
  let status = 0;
  try {
    const headers = token ? { Authorization: `PaymentLink ${token}` } : { Cookie: cookie, 'X-CSRF-TOKEN': csrf };
    if (token || method !== 'GET') headers.Origin = origin;
    if (body !== undefined) headers['Content-Type'] = 'application/json';
    const response = await fetch(`${origin}/api/v1/${path}`, { method, headers,
      body: body === undefined ? undefined : JSON.stringify(body), signal: AbortSignal.timeout(15_000) });
    status = response.status;
    if (!token) for (const header of response.headers.getSetCookie()) cookie = header.split(';', 1)[0];
    const value = status === 204 ? undefined : await response.json();
    if (status !== expected) throw new Error(`Unexpected HTTP status ${status} for ${operation ?? method}`);
    if (operation) samples.push({ operation, ms: performance.now() - start, ok: true, status });
    return value;
  } catch {
    if (!operation) throw new Error(`Fixture setup failed with HTTP ${status}`);
    samples.push({ operation, ms: performance.now() - start, ok: false, status });
    return undefined;
  }
}

async function bootstrap() { csrf = (await request('GET', 'auth/csrf', 200)).token; }
await bootstrap();
await request('POST', 'auth/register', 201, { body: { ...account, displayName: 'Workload collector' } });
await request('POST', 'auth/sign-in', 200, { body: account });
await bootstrap();
const group = await request('POST', 'groups', 201, { body: { name: 'Workload roster' } });
const participants = [];
for (let i = 0; i < 100; i++) {
  const participant = await request('POST', 'participants', 201, { body: { name: `Fictional participant ${i + 1}` } });
  participants.push(participant.id);
  await request('PUT', `groups/${group.id}/members/${participant.id}`, 201);
}
const cycles = [];
for (let i = 0; i < 12; i++) {
  const cycle = await request('POST', 'collections', 201, { body: { groupId: group.id,
    title: `Fictional cycle ${i + 1}`, amountPaise: '12500', dueDate: i % 2 ? '2099-01-01' : '2020-01-01' } });
  assert.equal(cycle.selectedParticipantCount, 100);
  if (i < 11) {
    const activation = await request('POST', `collections/${cycle.id}/activate`, 200, { body: { reviewedDraftVersion: cycle.draftVersion } });
    assert.equal(activation.issuedObligationCount, 100);
    const page = await request('GET', `collections/${cycle.id}/obligations?size=100`, 200);
    assert.equal(page.items.length, 100);
    cycles.push({ id: cycle.id, obligations: page.items.map(item => item.id) });
  } else cycles.push({ id: cycle.id });
}
const tokens = [];
for (let i = 0; i < 5; i++) {
  const link = await request('GET', `obligations/${cycles[i].obligations[0]}/payment-link`, 200);
  tokens.push(new URL(link.shareUrl).hash.slice(1));
}
const reads = (path, operation) => request('GET', path, 200, { operation });
const rounds = 12;
const thinkTimeMs = 8000; // At most 13 collector operations per round, within the normal 120/minute budget.
const measuredStart = performance.now();
async function collector() {
  for (let i = 0; i < rounds; i++) {
    const cycle = cycles[i % 11];
    const obligation = cycle.obligations[1 + i];
    await reads('participants?size=25', 'listParticipants');
    await reads('groups?size=25', 'listGroups');
    await reads(`groups/${group.id}/members?size=25`, 'listMembers');
    await reads('collections?size=25', 'listCollections');
    await reads(`collections/${cycle.id}`, 'getCollection');
    await reads(`collections/${cycle.id}/obligations?size=25`, 'listObligations');
    await reads(`collections/${cycle.id}/obligations?size=25&status=${i % 2 ? 'OUTSTANDING' : 'OVERDUE'}`, 'listObligations (filtered)');
    await reads(`collections/${cycles[11].id}/preview`, 'previewCollection');
    await reads(`collections/${cycle.id}/reconciliation`, 'getReconciliation');
    await reads(`obligations/${obligation}`, 'getObligation');
    await request('PUT', `participants/${participants[i]}`, 200, { operation: 'updateParticipant', body: { name: `Updated fictional participant ${i + 1}`, contactEmail: null, contactPhone: null } });
    const payment = await request('POST', `obligations/${obligation}/manual-payments`, 201, { operation: 'confirmManualPayment', body: {
      manualRequestId: randomUUID(), channel: 'MANUAL_CASH', amountPaise: '12500', paymentDate: '2020-01-01' } });
    if (payment) await request('POST', `obligations/${obligation}/payments/${payment.id}/reverse`, 200, {
      operation: 'reverseManualPayment', body: { reason: 'Fictional workload correction' } });
    await pause(thinkTimeMs);
  }
}
async function guest(token) {
  for (let i = 0; i < rounds; i++) {
    await request('GET', 'guest/payment-request', 200, { token, operation: 'getGuestPaymentRequest' });
    await pause(thinkTimeMs);
  }
}
const maximumConcurrentUsers = 5;
await Promise.all([collector(), ...tokens.slice(0, 4).map(guest)]);
const measuredMs = performance.now() - measuredStart;
// Separate asynchronous test; poll with a guest capability and discard raw responses.
const asyncStart = performance.now();
const initiation = await request('POST', 'guest/payment-request/attempts', 202, { token: tokens[4],
  operation: 'initiateGuestAttempt', body: { expectedLatestAttemptNumber: null } });
assert.equal(initiation?.latestAttempt?.status, 'PENDING');
let final;
for (let i = 0; i < 30; i++) {
  await pause(1000);
  final = await request('GET', 'guest/payment-request', 200, { token: tokens[4] });
  if (final.latestAttempt.status !== 'PENDING') break;
}
assert.equal(final.latestAttempt.status, 'SUCCEEDED');
assert.equal(final.obligationStatus, 'PAID');
const asyncObservedMs = performance.now() - asyncStart;
const asyncBusinessMs = Date.parse(final.latestAttempt.resolvedAt) - Date.parse(final.latestAttempt.initiatedAt);
function summarize(rows) {
  const times = rows.map(row => row.ms).sort((a, b) => a - b);
  const rank = percentile => Math.round(times[Math.ceil(times.length * percentile) - 1] * 100) / 100;
  const ok = rows.filter(row => row.ok).length;
  return { requests: rows.length, successful: ok, failed: rows.length - ok,
    medianMs: rank(.5), p95Ms: rank(.95), maxMs: rank(1),
    within2Seconds: rows.filter(row => row.ok && row.ms <= 2000).length,
    failuresByStatus: Object.fromEntries([...new Set(rows.filter(row => !row.ok).map(row => row.status))]
      .map(status => [status, rows.filter(row => !row.ok && row.status === status).length])) };
}
const interactive = samples.filter(row => row.operation !== 'initiateGuestAttempt');
const results = { participants: 100, cycles: 12, activatedCycles: 11, draftCycles: 1, issuedObligations: 1100,
  maximumConcurrentUsers, thinkTimeMs, measuredMs: Math.round(measuredMs), rounds, interactive: summarize(interactive),
  operations: Object.fromEntries([...new Set(samples.map(row => row.operation))].map(operation => [operation, summarize(samples.filter(row => row.operation === operation))])),
  asyncObservedMs: Math.round(asyncObservedMs), asyncBusinessMs };
console.log(JSON.stringify(results, null, 2));
if (results.interactive.failed || results.interactive.within2Seconds / results.interactive.requests < .95) process.exitCode = 1;

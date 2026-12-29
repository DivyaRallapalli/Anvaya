// Local TLS verification only, against a new isolated production-profile database.
import process from 'node:process';
import { randomUUID } from 'node:crypto';
import { setTimeout as pause } from 'node:timers/promises';
import assert from 'node:assert/strict';

const origin = process.argv[2];
assert.match(origin, /^https:\/\/localhost:\d+$/);
let cookie = '', csrf = '';
async function call(method, path, expected, body, token, requestOrigin = origin) {
  const headers = token ? { Authorization: `PaymentLink ${token}` } : { Cookie: cookie, 'X-CSRF-TOKEN': csrf };
  headers.Origin = requestOrigin;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const response = await fetch(`${origin}/api/v1/${path}`, {
    method, headers, body: body === undefined ? undefined : JSON.stringify(body), signal: AbortSignal.timeout(15000)
  });
  if (response.status !== expected) throw new Error(`${method} ${path.split('/')[0]} returned ${response.status}, expected ${expected}`);
  if (!token) for (const header of response.headers.getSetCookie()) {
    assert.ok(header.startsWith('__Host-ANVAYA_SESSION='));
    assert.match(header, /; Secure(?:;|$)/i);
    assert.match(header, /; HttpOnly(?:;|$)/i);
    assert.match(header, /; SameSite=Lax(?:;|$)/i);
    assert.ok(!/; Domain=/i.test(header));
    cookie = header.split(';', 1)[0];
  }
  assert.ok(response.headers.get('strict-transport-security'), 'Missing HSTS');
  assert.ok(response.headers.get('content-security-policy')?.includes("frame-ancestors 'none'"));
  return response.status === 204 ? undefined : response.json();
}
const shell = await fetch(origin);
assert.equal(shell.status, 200);
assert.match(await shell.text(), /<title>Anvaya<\/title>/);
assert.equal((await fetch(`${origin}/actuator/health`)).status, 404);
assert.equal((await fetch(`${origin}/actuator/metrics`)).status, 404);
csrf = (await call('GET', 'auth/csrf', 200)).token;
const account = { email: `production-smoke-${randomUUID()}@example.test`, password: `Fictional-${randomUUID()}` };
await call('POST', 'auth/register', 403, { ...account, displayName: 'Fictional collector' }, undefined, 'https://foreign.example.test');
await call('POST', 'auth/register', 201, { ...account, displayName: 'Fictional collector' });
await call('POST', 'auth/sign-in', 200, account);
csrf = (await call('GET', 'auth/csrf', 200)).token;
const group = await call('POST', 'groups', 201, { name: 'Fictional roster' });
const participant = await call('POST', 'participants', 201, { name: 'Failure Retry' });
await call('PUT', `groups/${group.id}/members/${participant.id}`, 201);
const cycle = await call('POST', 'collections', 201, { groupId: group.id, title: 'Simulation demonstration', amountPaise: '10000', dueDate: '2099-01-01' });
await call('POST', `collections/${cycle.id}/activate`, 200, { reviewedDraftVersion: cycle.draftVersion });
const obligation = (await call('GET', `collections/${cycle.id}/obligations`, 200)).items[0];
const link = await call('GET', `obligations/${obligation.id}/payment-link`, 200);
assert.equal(new URL(link.shareUrl).origin, origin);
const token = new URL(link.shareUrl).hash.slice(1);
await call('POST', 'guest/payment-request/attempts', 202, { expectedLatestAttemptNumber: null }, token);
let guest;
for (let i = 0; i < 30; i++) {
  await pause(1000);
  guest = await call('GET', 'guest/payment-request', 200, undefined, token);
  if (guest.latestAttempt.status !== 'PENDING') break;
}
// With demo disabled, the same fictional name/title succeeds on first attempt.
assert.equal(guest.latestAttempt.status, 'SUCCEEDED');
assert.equal(guest.obligationStatus, 'PAID');
const oversized = await fetch(`${origin}/api/v1/auth/register`, { method: 'POST', body: 'x'.repeat(256 * 1024 + 1) });
assert.equal(oversized.status, 413);
const problem = await oversized.json();
assert.equal(problem.code, 'REQUEST_TOO_LARGE');
assert.equal(problem.requestId, oversized.headers.get('x-request-id'));
assert.match(problem.requestId, /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/);
const malformed = await fetch(`${origin}/api/v1/unknown`, { headers: { 'X-Example': 'x'.repeat(9000) } });
assert.equal(malformed.status, 400);
const malformedProblem = await malformed.json();
assert.equal(malformedProblem.code, 'MALFORMED_REQUEST');
assert.equal(malformedProblem.requestId, malformed.headers.get('x-request-id'));
assert.equal(malformed.headers.get('x-frame-options'), 'DENY');
console.log('Production-profile loopback TLS smoke passed: secure session cookie, CSP/HSTS, foreign origin rejection, private management, canonical link, demo disabled, correlated proxy 400 and 413.');
// Vary untrusted forwarding headers while exceeding the proxy's per-IP burst.
const burst = await Promise.all(Array.from({ length: 80 }, async (_, index) => {
  const response = await fetch(`${origin}/api/v1/unknown`, {
    headers: { 'X-Forwarded-For': `198.51.100.${index + 1}` }, signal: AbortSignal.timeout(15000)
  });
  if (response.status === 429) {
    const rejection = await response.json();
    assert.equal(rejection.code, 'RATE_LIMIT_EXCEEDED');
    assert.equal(rejection.requestId, response.headers.get('x-request-id'));
    assert.match(response.headers.get('retry-after'), /^[1-9][0-9]*$/);
    return 1;
  }
  assert.equal(response.status, 403);
  await response.arrayBuffer();
  return 0;
}));
assert.ok(burst.some(Boolean), 'Expected proxy admission rejection despite forged forwarding headers');
console.log('Production proxy burst: safe correlated 429 and Retry-After verified.');

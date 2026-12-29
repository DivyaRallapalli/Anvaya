// Disposable seeded release only. Report outcomes, never credential-bearing responses.
import process from 'node:process';
import { readFile } from 'node:fs/promises';
import { setTimeout as pause } from 'node:timers/promises';
import assert from 'node:assert/strict';

const [envFile, mode] = process.argv.slice(2);
if (!envFile || !['pay', 'recheck'].includes(mode)) throw new Error('Usage: node release/smoke.mjs RELEASE_ENV pay|recheck');
const config = Object.fromEntries((await readFile(envFile, 'utf8')).trim().split('\n').map(line => {
  const separator = line.indexOf('=');
  return [line.slice(0, separator), line.slice(separator + 1)];
}));
const origin = config.ANVAYA_PUBLIC_ORIGIN;
assert.match(origin, /^http:\/\/127\.0\.0\.1:\d+$/);
let cookie = '', csrf = '';
async function call(method, path, expected, body, token) {
  const headers = token ? { Authorization: `PaymentLink ${token}` } : { Cookie: cookie, 'X-CSRF-TOKEN': csrf };
  headers.Origin = origin;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const response = await fetch(`${origin}/api/v1/${path}`, {
    method, headers, body: body === undefined ? undefined : JSON.stringify(body), signal: AbortSignal.timeout(15000)
  });
  if (response.status !== expected) throw new Error(`${method} ${path.split('/')[0]} returned ${response.status}, expected ${expected}`);
  if (!token) for (const header of response.headers.getSetCookie()) cookie = header.split(';', 1)[0];
  return response.json();
}
async function signIn() {
  csrf = (await call('GET', 'auth/csrf', 200)).token;
  await call('POST', 'auth/sign-in', 200, { email: 'simulation-demo@example.test', password: config.ANVAYA_DEMO_PASSWORD });
  csrf = (await call('GET', 'auth/csrf', 200)).token;
}
async function simulate(token, previous, finalStatus) {
  const started = await call('POST', 'guest/payment-request/attempts', 202, { expectedLatestAttemptNumber: previous }, token);
  assert.equal(started.latestAttempt.status, 'PENDING');
  for (let attempt = 0; attempt < 30; attempt++) {
    await pause(1000);
    const guest = await call('GET', 'guest/payment-request', 200, undefined, token);
    if (guest.latestAttempt.status !== 'PENDING') {
      assert.equal(guest.latestAttempt.status, finalStatus);
      assert.equal(guest.latestAttempt.attemptNumber, (previous ?? 0) + 1);
      if (finalStatus === 'SUCCEEDED') assert.equal(guest.obligationStatus, 'PAID');
      return;
    }
  }
  throw new Error('Simulation outcome was not recorded within 30 seconds');
}
const shell = await fetch(origin, { signal: AbortSignal.timeout(15000) });
assert.equal(shell.status, 200);
assert.match(await shell.text(), /<title>Anvaya<\/title>/);
assert.ok(shell.headers.get('content-security-policy')?.includes("script-src 'self'"));
await signIn();
const collections = await call('GET', 'collections', 200);
const cycle = collections.items.find(item => item.title === 'Simulation demonstration');
assert.ok(cycle, 'Expected seeded fictional collection');
const obligations = (await call('GET', `collections/${cycle.id}/obligations`, 200)).items;
assert.equal(obligations.length, 2);
if (mode === 'pay') {
  for (const name of ['Successful Payment', 'Failure Retry']) {
    const obligation = obligations.find(item => item.participantNameAtIssue === name);
    assert.ok(obligation);
    const link = await call('GET', `obligations/${obligation.id}/payment-link`, 200);
    const token = new URL(link.shareUrl).hash.slice(1);
    if (name === 'Failure Retry') {
      await simulate(token, null, 'FAILED');
      await simulate(token, 1, 'SUCCEEDED');
    } else await simulate(token, null, 'SUCCEEDED');
  }
}
const reconciled = await call('GET', `collections/${cycle.id}/reconciliation`, 200);
// Reconciliation uses the same totals structure as the collection dashboard.
assert.equal(reconciled.totals.completionPercentDisplay, '100.00');
for (const obligation of obligations) {
  const detail = await call('GET', `obligations/${obligation.id}`, 200);
  assert.equal(detail.status, 'PAID');
  const attempts = (await call('GET', `obligations/${obligation.id}/attempts`, 200)).items;
  assert.equal(attempts.length, obligation.participantNameAtIssue === 'Failure Retry' ? 2 : 1);
  for (const attempt of attempts) {
    const deliveries = await call('GET', `obligations/${obligation.id}/attempts/${attempt.id}/deliveries`, 200);
    assert.ok(deliveries.items.length >= 1);
  }
}
console.log(`Release smoke ${mode}: packaged shell, seeded sign-in, two paid obligations, three attempts, delivery history and 100% reconciliation verified.`);

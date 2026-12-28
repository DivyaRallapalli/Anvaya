// IMP-017: validate live representative request/response contracts for all 38 approved operations.
// Use only an isolated loopback application. Output operation names, counts and safe diagnostics.
/* global fetch, AbortSignal, console */
import assert from 'node:assert/strict';
import process from 'node:process';
import { readFileSync } from 'node:fs';
import { URL } from 'node:url';
import { randomUUID } from 'node:crypto';
import { setTimeout as pause } from 'node:timers/promises';
import Ajv2020 from '@redocly/ajv/dist/2020.js';
import addFormats from 'ajv-formats';
import { parseYaml } from '@redocly/openapi-core';

const origin = process.env.ANVAYA_WORKLOAD_ORIGIN ?? 'http://127.0.0.1:28090';
assert.match(origin, /^http:\/\/127\.0\.0\.1:\d+$/);
assert.equal(process.env.ANVAYA_WORKLOAD_ISOLATED, '1');
const document = parseYaml(readFileSync(new URL('../../docs/architecture/openapi.yaml', import.meta.url), 'utf8'));
const schemaId = 'https://anvaya.example/openapi';
const ajv = new Ajv2020({ strict: false, allErrors: true });
addFormats(ajv);
ajv.addSchema({ $id: schemaId, components: document.components });
function absoluteRefs(node) {
  if (Array.isArray(node)) return node.map(absoluteRefs);
  if (node && typeof node === 'object') return Object.fromEntries(Object.entries(node).map(([key, value]) =>
    [key, key === '$ref' && typeof value === 'string' && value.startsWith('#') ? schemaId + value : absoluteRefs(value)]));
  return node;
}
function resolve(node) {
  return node?.$ref ? node.$ref.slice(2).split('/').reduce((value, part) => value[part], document) : node;
}
const operations = new Map(Object.entries(document.paths).flatMap(([path, item]) =>
  Object.entries(item).filter(([, operation]) => operation.operationId)
    .map(([method, operation]) => [operation.operationId, { path, method: method.toUpperCase(), operation }])));
assert.equal(operations.size, 38);
const validated = new Set();
const requestIds = new Set();
let requests = 0, anonymousDenials = 0, csrfDenials = 0, guestDenials = 0;
let collectorAdmissions = 0, guestAdmissions = 0;
const rateChecks = [];
let cookie = '', csrf = '';
function checkSchema(schema, value, id, context) {
  const check = ajv.compile(absoluteRefs(schema));
  // Never include received values or Ajv error params in diagnostics.
  if (!check(value)) throw new Error(`${id} ${context} schema rejected: ${check.errors.map(e => `${e.instancePath} ${e.keyword}`).join(', ')}`);
}
async function exchange(id, path, expected, options = {}) {
  const { method, operation } = operations.get(id);
  const headers = { Origin: origin };
  if (options.mode === 'guest') headers.Authorization = `PaymentLink ${options.token}`;
  else if (options.mode !== 'anonymous') {
    headers.Cookie = cookie;
    if (options.mode !== 'no-csrf') headers['X-CSRF-TOKEN'] = csrf;
  }
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';
  if (!options.negative && operation.requestBody) {
    const media = resolve(operation.requestBody).content['application/json'];
    checkSchema(media.schema, options.body, id, 'request');
  }
  const response = await fetch(`${origin}/api/v1${path}`, { method, headers,
    body: options.body === undefined ? undefined : JSON.stringify(options.body), signal: AbortSignal.timeout(15_000) });
  requests++;
  if ((response.status !== 429 || options.collectorAdmitted) && options.mode !== 'anonymous' && options.mode !== 'guest'
      && !['getCsrf', 'register', 'signIn', 'getMe', 'signOut'].includes(id)) collectorAdmissions++;
  if (response.status !== 429 && options.mode === 'guest') guestAdmissions++;
  if (response.status === 429) {
    assert.match(response.headers.get('retry-after') ?? '', /^[1-9][0-9]*$/, `${id} Retry-After`);
  }
  if (response.status !== expected) throw new Error(`${id} expected ${expected}, received ${response.status}`);
  const specification = resolve(operation.responses[String(response.status)]);
  assert(specification, `${id} status absent from contract`);
  const requestId = response.headers.get('x-request-id');
  assert(requestId && !requestIds.has(requestId), `${id} missing or repeated independent correlation`);
  requestIds.add(requestId);
  assert.equal(response.headers.get('cache-control'), 'no-store', `${id} cache control`);
  assert.equal(response.headers.get('referrer-policy'), 'no-referrer', `${id} referrer protection`);
  if (!options.negative && options.mode !== 'guest') for (const header of response.headers.getSetCookie()) cookie = header.split(';', 1)[0];
  if (options.mode === 'guest') assert.equal(response.headers.getSetCookie().length, 0, `${id} guest cookie`);
  if (response.status === 204) {
    assert.equal((await response.text()).length, 0, `${id} empty body`);
    return;
  }
  const mediaType = response.headers.get('content-type')?.split(';')[0];
  const media = specification.content?.[mediaType];
  assert(media, `${id} unexpected media type`);
  const payload = await response.json();
  checkSchema(media.schema, payload, id, 'response');
  if (options.code) {
    assert.equal(payload.code, options.code, `${id} problem code`);
    assert.equal(payload.requestId, requestId, `${id} correlation`);
    assert.equal(payload.status, expected, `${id} problem status`);
  }
  return payload;
}
async function exercise(id, parameters, expected, body, token) {
  const { path, operation } = operations.get(id);
  const resolvedPath = path.replace(/\{([^}]+)\}/g, (_, name) => {
    const value = parameters[name];
    assert.match(value, /^[1-9][0-9]*$/);
    return value;
  });
  const security = operation.security?.[0] ?? {};
  const isGuest = id === 'getGuestPaymentRequest' || id === 'initiateGuestAttempt';
  const bootstrap = id === 'register' || id === 'signIn';
  if (isGuest) {
    await exchange(id, resolvedPath, 404, { mode: 'anonymous', negative: true, body, code: 'INVALID_PAYMENT_LINK' });
    guestDenials++;
  } else if (Object.hasOwn(security, 'SessionCookie') && !bootstrap) {
    await exchange(id, resolvedPath, 401, { mode: 'anonymous', negative: true, body, code: 'AUTHENTICATION_REQUIRED' });
    anonymousDenials++;
  }
  if (Object.hasOwn(security, 'CsrfHeader')) {
    await exchange(id, resolvedPath, 403, { mode: 'no-csrf', negative: true, body, code: 'CSRF_INVALID' });
    csrfDenials++;
  }
  const result = await exchange(id, resolvedPath, expected, { body, ...(isGuest ? { mode: 'guest', token } : {}) });
  validated.add(id);
  return result;
}
const run = (id, expected, body, parameters = {}, token) => exercise(id, parameters, expected, body, token);
const account = { email: `contract-${randomUUID()}@example.test`, password: `Fictional contract ${randomUUID()}` };
csrf = (await run('getCsrf', 200)).token;
await run('register', 201, { ...account, displayName: 'Contract collector' });
await run('signIn', 200, account);
csrf = (await run('getCsrf', 200)).token;
await run('getMe', 200);
const alice = await run('createParticipant', 201, { name: 'Fictional first' });
const bob = await run('createParticipant', 201, { name: 'Fictional second' });
await run('listParticipants', 200);
await run('getParticipant', 200, undefined, { p: alice.id });
await run('updateParticipant', 200, { name: 'Updated fictional first', contactEmail: null, contactPhone: null }, { p: alice.id });
const group = await run('createGroup', 201, { name: 'Contract roster' });
await run('listGroups', 200);
await run('getGroup', 200, undefined, { g: group.id });
await run('addMember', 201, undefined, { g: group.id, p: alice.id });
await run('addMember', 201, undefined, { g: group.id, p: bob.id });
await run('listMembers', 200, undefined, { g: group.id });
const draft = await run('createCollection', 201, { groupId: group.id, title: 'Contract cycle', amountPaise: '12000', dueDate: '2099-01-01' });
const c = draft.id;
const edited = await run('editDraft', 200, { expectedDraftVersion: draft.draftVersion, title: 'Reviewed contract cycle', amountPaise: '12500', dueDate: '2099-01-01', participantIds: [alice.id, bob.id] }, { c });
await run('previewCollection', 200, undefined, { c });
await run('activateCollection', 200, { reviewedDraftVersion: edited.draftVersion }, { c });
await run('removeMember', 204, undefined, { g: group.id, p: bob.id });
await run('listCollections', 200);
await run('getCollection', 200, undefined, { c });
const obligations = await run('listObligations', 200, undefined, { c });
const o = obligations.items.find(item => item.participantId === alice.id).id;
const second = obligations.items.find(item => item.participantId === bob.id).id;
await run('getObligation', 200, undefined, { o });
await run('getReconciliation', 200, undefined, { c });
const manual = { manualRequestId: randomUUID(), channel: 'MANUAL_CASH', amountPaise: '12500', paymentDate: '2020-01-01' };
const payment = await run('confirmManualPayment', 201, manual, { o });
await run('listPayments', 200, undefined, { o });
await run('getPayment', 200, undefined, { o, p: payment.id });
await run('reverseManualPayment', 200, { reason: 'Fictional correction' }, { o, p: payment.id });
await run('cancelObligation', 200, { reason: 'Fictional cancellation' }, { o: second });
const link = await run('getPaymentLink', 200, undefined, { o });
await run('revokePaymentLink', 200, undefined, { o, l: link.id });
const successor = await run('regeneratePaymentLink', 201, undefined, { o, l: link.id });
const reminder = await run('prepareReminder', 200, undefined, { o });
await run('authorizeReminderCopy', 200, { reviewedLinkId: reminder.linkId }, { o });
const token = new URL(successor.shareUrl).hash.slice(1);
await run('getGuestPaymentRequest', 200, undefined, {}, token);
await run('initiateGuestAttempt', 202, { expectedLatestAttemptNumber: null }, {}, token);
let attempt;
for (let i = 0; i < 30; i++) {
  await pause(1000);
  const current = await run('listAttempts', 200, undefined, { o });
  attempt = current.items[0];
  if (attempt.status !== 'PENDING') break;
}
assert.equal(attempt.status, 'SUCCEEDED');
await run('listDeliveries', 200, undefined, { o, a: attempt.id });
if (process.env.ANVAYA_CONTRACT_DEFAULT_LIMITS === '1') {
  // Three financial commands already committed. Replays after reversal and simulated fulfillment
  // consume admission but must keep the immutable original and create no new financial effect.
  const manualPath = `/obligations/${o}/manual-payments`;
  for (let i = 0; i < 27; i++) {
    const replay = await exchange('confirmManualPayment', manualPath, 200, { body: manual });
    assert.equal(replay.id, payment.id);
    assert.equal(replay.status, 'REVERSED');
    assert.equal(replay.replayed, true);
  }
  await exchange('confirmManualPayment', manualPath, 429, { body: manual, negative: true, code: 'RATE_LIMIT_EXCEEDED', collectorAdmitted: true });
  const paid = await exchange('getObligation', `/obligations/${o}`, 200);
  assert.equal(paid.status, 'PAID');
  assert.equal(paid.activePayment.channel, 'SIMULATED');
  const history = await exchange('listPayments', `/obligations/${o}/payments`, 200);
  assert.equal(history.totalItems, '2');
  rateChecks.push('financial commands: 30 admitted, 31st rejected; history preserved');
  const guestPath = '/guest/payment-request';
  while (guestAdmissions < 60) {
    const view = await exchange('getGuestPaymentRequest', guestPath, 200, { mode: 'guest', token });
    assert.equal(view.obligationStatus, 'PAID');
  }
  await exchange('getGuestPaymentRequest', guestPath, 429, { mode: 'guest', token, negative: true, code: 'RATE_LIMIT_EXCEEDED' });
  rateChecks.push('guest capability: 60 admitted, 61st rejected');
  while (collectorAdmissions < 120) await exchange('getParticipant', `/participants/${alice.id}`, 200);
  await exchange('getParticipant', `/participants/${alice.id}`, 429, { negative: true, code: 'RATE_LIMIT_EXCEEDED' });
  rateChecks.push('general collector: 120 admitted, 121st rejected');
}
await run('signOut', 204);
assert.equal(validated.size, operations.size);
console.log(JSON.stringify({ operations: [...validated].sort(), successfulOperations: validated.size, requests,
  anonymousDenials, csrfDenials, guestDenials, rateChecks, independentCorrelationIds: requestIds.size }, null, 2));

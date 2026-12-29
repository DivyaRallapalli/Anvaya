import { expect, test as baseTest } from '@playwright/test';
import type { Request } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { randomUUID } from 'node:crypto';

const operations = JSON.parse(readFileSync(new URL('../scripts/api-operations.json', import.meta.url), 'utf8')) as { method: string; path: string }[];

// Only approved route templates and bounded, non-sensitive metadata reach CI output.
const routes = operations.map(operation => ({ ...operation,
  pattern: new RegExp('^' + operation.path.replace(/\{[^}]+\}/g, '[1-9][0-9]*') + '$') }));
function operationOf(request: Request) {
  const path = new URL(request.url()).pathname;
  return routes.find(route => route.method === request.method() && route.pattern.test(path));
}
type Observation = { method: string; route: string; status: number | 'failed'; code?: string; requestId?: string; retryAfter?: string };
const test = baseTest.extend<{ mark: (stage: string) => void }>({
  mark: async ({ context, page }, use, testInfo) => {
    const observations: Observation[] = [];
    const pending: Promise<void>[] = [];
    let collectorRequests = 0;
    let pageErrors = 0;
    let consoleErrors = 0;
    let stage = 'setup';
    context.on('request', request => {
      const operation = operationOf(request);
      if (operation && !operation.path.startsWith('/api/v1/auth/') && !operation.path.startsWith('/api/v1/guest/')) collectorRequests++;
    });
    context.on('response', response => {
      const operation = operationOf(response.request());
      if (!operation) return;
      const item: Observation = { method: operation.method, route: operation.path, status: response.status() };
      observations.push(item);
      if (response.status() >= 400) {
        const headers = response.headers();
        const correlation = headers['x-request-id'];
        if (correlation && /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/u.test(correlation)) item.requestId = correlation;
        const retryAfter = headers['retry-after'];
        if (retryAfter && /^[1-9][0-9]{0,5}$/u.test(retryAfter)) item.retryAfter = retryAfter;
        pending.push(response.json().then(value => {
          const codes = ['RATE_LIMIT_EXCEEDED', 'AUTHENTICATION_REQUIRED', 'CSRF_INVALID', 'FORBIDDEN', 'RESOURCE_NOT_FOUND',
            'INTERNAL_ERROR', 'TEMPORARY_FAILURE', 'COMMAND_OUTCOME_UNKNOWN', 'STALE_DRAFT_VERSION', 'ROSTER_CHANGED',
            'STALE_PAYMENT_LINK', 'INVALID_PAYMENT_LINK', 'MALFORMED_REQUEST', 'VALIDATION_FAILED'];
          if (codes.includes(value?.code)) item.code = value.code;
        }).catch(() => { /* Closed or aborted response; status and route remain available. */ }));
      }
    });
    context.on('requestfailed', request => {
      const operation = operationOf(request);
      if (operation) observations.push({ method: operation.method, route: operation.path, status: 'failed' });
    });
    page.on('pageerror', () => { pageErrors++; });
    page.on('console', message => { if (message.type() === 'error') consoleErrors++; });
    await use(value => { stage = value; });
    if (testInfo.status === 'skipped') return;
    await Promise.allSettled(pending);
    const statusCounts: Record<string, number> = {};
    for (const item of observations) statusCounts[item.status] = (statusCounts[item.status] ?? 0) + 1;
    const failed = testInfo.status !== testInfo.expectedStatus;
    const state = failed && !page.isClosed() ? {
      workspace: await page.getByRole('heading', { name: 'Your workspace' }).count(),
      createForm: await page.getByLabel('Source group').count(),
      completion: await page.getByLabel('Collection completion').count(),
      alerts: await page.getByRole('alert').count(),
      loading: await page.getByText(/Loading (collections|groups|financial details)…/).count(),
    } : undefined;
    console.log('Collection journey diagnostics ' + JSON.stringify({ stage, collectorRequests, statusCounts, pageErrors, consoleErrors,
      errors: observations.filter(item => typeof item.status === 'number' && item.status >= 400).slice(-20),
      ...(failed ? { state, recent: observations.slice(-20) } : {}) }));
  },
});

test.use({ trace: 'off' });

test('collection review, roster revalidation and activation support exact previews and safe replay', async ({ page, context, mark }) => {
  test.setTimeout(90_000);
  let duplicateComponentKey = false;
  page.on('console', message => {
    if (message.type() === 'error' && message.text().includes('Encountered two children with the same key')) duplicateComponentKey = true;
  });
  test.skip(process.env.ANVAYA_LIVE_TEST !== '1', 'Requires running backend and PostgreSQL');
  const base = process.env.ANVAYA_PACKAGED_TEST === '1'
    ? `http://127.0.0.1:${process.env.ANVAYA_LOCAL_API_PORT ?? '8080'}` : '';
  const password = `Fictional passphrase ${randomUUID()}`;
  await page.goto(`${base}/register`);
  await page.getByLabel('Display name').fill('Fictional collector');
  const email = `draft-${randomUUID()}@example.test`;
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByText('Account created.')).toBeVisible();
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'Add participant' }).click();
  await page.getByLabel('Name', { exact: true }).fill('First member');
  await page.getByRole('button', { name: 'Save participant' }).click();
  await expect(page.getByText('Participant created.')).toBeVisible();
  await page.getByRole('button', { name: 'Groups', exact: true }).click();
  await page.getByRole('button', { name: 'Create group' }).click();
  await page.getByLabel('Group name').fill('Collection roster');
  await page.getByRole('button', { name: 'Save group' }).click();
  await expect(page.getByText('Group created.')).toBeVisible();
  const choice = page.getByLabel('Select participant');
  await choice.selectOption((await choice.locator('option').nth(1).getAttribute('value'))!);
  await page.getByRole('button', { name: 'Add to group' }).click();
  await expect(page.getByText('Participant included in group.')).toBeVisible();

  async function openCollectionForm() {
    await expect(page.getByText('Loading collections…', { exact: true })).toHaveCount(0);
    await page.getByRole('button', { name: 'Create collection', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Create collection', exact: true })).toBeVisible();
    const source = page.getByLabel('Source group');
    await expect(source.getByRole('option', { name: 'Collection roster (1 members)', exact: true })).toHaveCount(1);
    await source.selectOption({ label: 'Collection roster (1 members)' });
    await expect(page.getByLabel('First member', { exact: true })).toBeChecked();
  }

  mark('initial source group');
  await page.getByRole('button', { name: 'Collections', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'No collections yet' })).toBeVisible();
  await openCollectionForm();
  await page.getByLabel('Collection title').fill('December fees');
  await page.getByLabel('Amount per participant (INR)').fill('90071992547409.93');
  await page.getByLabel('Due date (IST)').fill('2020-12-15');
  await page.getByRole('button', { name: 'Save and preview' }).click();
  await expect(page.getByRole('heading', { name: 'Collection preview' })).toBeVisible();
  await expect(page.getByText('Projected total')).toContainText('₹9,00,71,99,25,47,409.93');
  await expect(page.getByText('Draft · Version 0')).toBeVisible();
  await page.getByRole('button', { name: 'Edit draft' }).click();
  const secondTab = await context.newPage();
  await secondTab.goto(`${base}/workspace`);
  await secondTab.getByRole('button', { name: 'Collections', exact: true }).click();
  await secondTab.getByRole('button', { name: 'Review December fees' }).click();
  await secondTab.getByRole('button', { name: 'Edit draft' }).click();
  await secondTab.getByLabel('Amount per participant (INR)').fill('12.34');
  await secondTab.getByRole('button', { name: 'Save and preview' }).click();
  await expect(secondTab.getByText('Draft · Version 1')).toBeVisible();
  await secondTab.close();
  await page.getByRole('button', { name: 'Save and preview' }).click();
  await expect(page.getByRole('alert')).toContainText('This draft has changed.');
  await page.getByRole('button', { name: 'Reload preview' }).click();
  await expect(page.getByText('Draft · Version 1')).toBeVisible();

  const rosterTab = await context.newPage();
  await rosterTab.goto(`${base}/workspace`);
  await rosterTab.getByRole('button', { name: 'Collections', exact: true }).click();
  await rosterTab.getByRole('button', { name: 'Review December fees' }).click();
  await rosterTab.getByRole('button', { name: 'Edit draft' }).click();
  await rosterTab.getByRole('button', { name: 'Save and preview' }).click();
  await expect(rosterTab.getByText('Draft · Version 2')).toBeVisible();
  await page.getByRole('button', { name: 'Activate collection' }).click();
  await page.getByRole('button', { name: 'Confirm activation', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('This draft has changed.');
  await expect(page.getByRole('button', { name: 'Activate collection' })).toBeDisabled();
  await page.getByRole('button', { name: 'Refresh preview' }).click();
  await expect(page.getByText('Draft · Version 2')).toBeVisible();
  await rosterTab.getByRole('button', { name: 'Groups', exact: true }).click();
  await rosterTab.getByRole('button', { name: 'Collection roster · 1 members' }).click();
  await rosterTab.getByRole('button', { name: /Remove First member/ }).click();
  await expect(rosterTab.getByText('No members yet.')).toBeVisible();
  await rosterTab.close();
  await page.getByRole('button', { name: 'Activate collection' }).click();
  await page.getByRole('button', { name: 'Confirm activation', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('The group roster has changed.');
  await expect(page.getByRole('button', { name: 'Activate collection' })).toBeDisabled();
  await page.getByRole('button', { name: 'Refresh preview' }).click();
  await expect(page.getByText('First member (removed from group)')).toBeVisible();
  await expect(page.getByRole('alert')).toContainText('Remove participants who are no longer in the group.');
  await page.getByRole('button', { name: 'Edit draft' }).click();
  await page.getByLabel('Amount per participant (INR)').fill('1.001');
  await page.getByRole('button', { name: 'Save and preview' }).click();
  await expect(page.getByLabel('Amount per participant (INR)')).toHaveAttribute('aria-invalid', 'true');
  await page.getByLabel('Amount per participant (INR)').fill('12.34');
  await page.getByLabel('First member (removed from group)').uncheck();
  await page.getByRole('button', { name: 'Save and preview' }).click();
  await expect(page.getByText('Draft · Version 3')).toBeVisible();
  await expect(page.getByText('Projected total')).toContainText('₹0.00');
  await expect(page.getByText('Select at least one participant.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Activate collection' })).toBeDisabled();

  await page.getByRole('button', { name: 'Groups', exact: true }).click();
  await page.getByRole('button', { name: 'Collection roster · 0 members' }).click();
  const restored = page.getByLabel('Select participant');
  await restored.selectOption((await restored.locator('option').nth(1).getAttribute('value'))!);
  await page.getByRole('button', { name: 'Add to group' }).click();
  await expect(page.getByText('Participant included in group.')).toBeVisible();
  await page.getByRole('button', { name: 'Collections', exact: true }).click();
  await openCollectionForm();
  await page.getByLabel('Collection title').fill('January fees');
  await page.getByLabel('Amount per participant (INR)').fill('10.50');
  await page.getByLabel('Due date (IST)').fill('2027-01-20');
  await page.getByRole('button', { name: 'Save and preview' }).click();
  await expect(page.getByText('Draft · Version 0')).toBeVisible();
  await expect(page.getByText('Selected participants 1')).toBeVisible();
  await page.getByRole('button', { name: 'Back to collections' }).click();
  await expect(page.getByRole('button', { name: 'Review December fees' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Review January fees' })).toBeVisible();
  await page.getByRole('button', { name: 'Review January fees' }).click();
  await page.getByRole('button', { name: 'Activate collection' }).click();
  await expect(page.getByText('Issue 1 obligation totaling ₹10.50.')).toBeVisible();
  await page.getByRole('button', { name: 'Cancel activation' }).click();
  await expect(page.getByRole('button', { name: 'Activate collection' })).toBeEnabled();

  // The server commits the first activation, but its response is lost. Recovery is user initiated.
  let requests = 0;
  await page.route('**/api/v1/collections/*/activate', async route => {
    requests++;
    expect(route.request().postDataJSON()).toEqual({ reviewedDraftVersion: '0' });
    if (requests === 1) {
      const response = await route.fetch();
      expect(response.status()).toBe(200);
      const result = await response.json();
      expect(result.replayed).toBe(false);
      await route.abort('failed');
    } else {
      await route.continue();
    }
  });
  await page.getByRole('button', { name: 'Activate collection' }).click();
  await page.getByRole('button', { name: 'Confirm activation', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('The activation outcome is uncertain.');
  expect(requests).toBe(1);
  await expect(page.getByRole('button', { name: 'Edit draft' })).toBeDisabled();
  await page.reload();
  await page.getByRole('button', { name: 'Collections', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Check activation outcome' })).toBeVisible();
  expect(requests).toBe(1);
  const check = page.getByRole('button', { name: 'Check activation outcome' });
  await check.focus();
  await check.press('Enter');
  await expect(page.getByRole('heading', { name: 'Collection activated' })).toBeVisible();
  await expect(page.getByText('1 obligation issued.')).toBeVisible();
  await expect(page.getByText('Confirmed previously completed activation.')).toBeVisible();
  expect(requests).toBe(2);
  mark('first activated dashboard');
  await page.getByRole('button', { name: 'View collection dashboard' }).click();
  await expect(page.getByRole('heading', { name: 'January fees' })).toBeVisible();
  await expect(page.getByLabel('Collection completion')).toHaveAttribute('value', '0.00');
  await page.getByLabel('Obligation status').selectOption('PAID');
  await expect(page.getByText('No obligations match this filter.')).toBeVisible();
  await page.getByLabel('Obligation status').selectOption('');
  await page.getByRole('button', { name: 'View First member' }).click();
  await expect(page.getByRole('heading', { name: 'First member' })).toBeVisible();
  await expect(page.getByText('No active payment.')).toBeVisible();
  await expect(page.getByText('Current link: Available')).toBeVisible();
  // Confirm success only for a fulfilled clipboard write, then exercise denial and manual fallback.
  await page.evaluate(() => Object.defineProperty(navigator, 'clipboard', {
    configurable: true, value: { writeText: () => Promise.resolve() },
  }));
  await page.getByRole('button', { name: 'Copy payment link' }).click();
  await expect(page.getByText('Payment link copied.')).toBeVisible();
  await page.evaluate(() => Object.defineProperty(navigator, 'clipboard', {
    configurable: true, value: { writeText: () => Promise.reject(new Error('Clipboard denied')) },
  }));
  await page.getByRole('button', { name: 'Copy payment link' }).click();
  const link = page.getByLabel('Private payment link');
  await expect(link).toBeVisible();
  await expect(page.getByText('Payment link copied.')).toHaveCount(0);
  const originalUrl = await link.inputValue();
  const guestPage = await context.newPage();
  const guestRequests: string[] = [];
  let explicitGuestAuthorization = false;
  await guestPage.route('**/api/v1/guest/payment-request', async route => {
    const headers = await route.request().allHeaders();
    explicitGuestAuthorization = !headers.cookie && headers.authorization ===
      'PaymentLink ' + new URL(originalUrl).hash.slice(1);
    await route.continue();
  });
  guestPage.on('request', request => {
    if (request.url().includes('/api/v1/')) guestRequests.push(new URL(request.url()).pathname);
  });
  await guestPage.goto(`${base}/pay`);
  async function openPrivateLink(url: string) {
    await guestPage.evaluate(fragment => { window.location.hash = fragment; }, new URL(url).hash);
  }
  await openPrivateLink(originalUrl);
  await expect(guestPage.getByRole('heading', { name: 'January fees' })).toBeVisible();
  await expect(guestPage.getByText('₹10.50', { exact: true })).toBeVisible();
  await expect(guestPage.getByText('First member', { exact: true })).toHaveCount(0);
  expect(await guestPage.evaluate(() => !location.hash)).toBe(true);
  expect(guestRequests.every(path => path === '/api/v1/guest/payment-request')).toBe(true);
  expect(explicitGuestAuthorization).toBe(true);
  await guestPage.reload();
  await expect(guestPage.getByText('Reopen the original payment link to continue.')).toBeVisible();
  await openPrivateLink(originalUrl);
  await expect(guestPage.getByRole('heading', { name: 'January fees' })).toBeVisible();
  await guestPage.close();

  await page.getByRole('button', { name: 'Revoke link' }).click();
  await page.getByRole('button', { name: 'Confirm revocation' }).click();
  await expect(page.getByText('Payment link revoked.')).toBeVisible();
  await expect(page.getByText('Current link: Revoked')).toBeVisible();
  await expect(link).toHaveCount(0);
  await page.getByRole('button', { name: 'Regenerate link' }).click();
  await page.getByRole('button', { name: 'Confirm regeneration' }).click();
  await expect(page.getByText('Replacement link created.')).toBeVisible();
  await page.getByRole('button', { name: 'Copy payment link' }).click();
  await expect(link).toBeVisible();
  const replacementUrl = await link.inputValue();
  expect(replacementUrl !== originalUrl).toBe(true);
  const guestContext = await context.browser()!.newContext();
  try {
    const privatePage = await guestContext.newPage();
    await privatePage.goto(new URL('/pay', replacementUrl).href);
    await privatePage.evaluate(fragment => { location.hash = fragment; }, new URL(originalUrl).hash);
    await expect(privatePage.getByText('This payment link is invalid or revoked.')).toBeVisible();
    await privatePage.evaluate(fragment => { location.hash = fragment; }, new URL(replacementUrl).hash);
    await expect(privatePage.getByRole('heading', { name: 'January fees' })).toBeVisible();
    await privatePage.getByRole('button', { name: 'Start simulated payment' }).click();
    await expect(privatePage.getByText('Attempt 1 · PENDING')).toBeVisible();
    const deadline = await privatePage.getByText(/Deadline \(UTC\)/).textContent();
    await privatePage.reload();
    await privatePage.evaluate(fragment => { location.hash = fragment; }, new URL(replacementUrl).hash);
    await expect(privatePage.getByText(deadline!)).toBeVisible();
    await privatePage.close();
    // The payer page is closed while the durable result is processed.
    const obligationId = (await page.getByText(/Obligation \d+ · /).textContent())?.match(/Obligation (\d+)/)?.[1];
    expect(Boolean(obligationId)).toBe(true);
    await expect.poll(async () => page.evaluate(async id => {
      const response = await fetch(`/api/v1/obligations/${id}`);
      if (!response.ok) throw new Error(`Financial detail read failed: ${response.status}`);
      return (await response.json()).latestAttempt?.status;
    }, obligationId), { timeout: 30000, intervals: [1000] }).toBe('SUCCEEDED');
    await page.getByRole('button', { name: 'Refresh financial details' }).click();
    await expect(page.getByText('Attempt 1 · SUCCEEDED')).toBeVisible();
    const reopened = await guestContext.newPage();
    await reopened.goto(new URL('/pay', replacementUrl).href);
    await reopened.evaluate(fragment => { location.hash = fragment; }, new URL(replacementUrl).hash);
    await expect(reopened.getByText('Simulated payment successful.')).toBeVisible();
    expect(await reopened.evaluate(() => !location.hash && localStorage.length === 0 && sessionStorage.length === 0)).toBe(true);
    expect((await guestContext.cookies()).length).toBe(0);
  } finally { await guestContext.close(); }
  await page.getByRole('button', { name: 'Back to obligations' }).click();
  await expect(link).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'View First member' })).toBeVisible();

  await expect(page.getByLabel('Collection completion')).toHaveAttribute('value', '100.00');
  await page.getByRole('button', { name: 'View First member' }).click();
  await expect(page.getByText('Simulated online · ₹10.50')).toBeVisible();
  await expect(page.getByText('Attempt 1 · SUCCEEDED')).toBeVisible();
  await page.getByRole('button', { name: 'Show delivery history' }).click();
  await expect(page.getByText('SUCCESS · FIRST · ACCEPTED_SUCCESS')).toBeVisible();
  await page.getByRole('button', { name: 'Back to obligations' }).click();
  await page.getByRole('button', { name: 'Back to collections' }).click();
  await expect(page.getByRole('button', { name: 'View January fees' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Review January fees' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Review December fees' })).toBeVisible();
  mark('repeat cycle creation');
  // Reuse the current roster for a second independent issued cycle.
  await page.unroute('**/api/v1/collections/*/activate');
  await openCollectionForm();
  await page.getByLabel('Collection title').fill('February fees');
  await page.getByLabel('Amount per participant (INR)').fill('20.00');
  await page.getByLabel('Due date (IST)').fill('2020-02-20');
  await page.getByRole('button', { name: 'Save and preview' }).click();
  await page.getByRole('button', { name: 'Activate collection' }).click();
  await page.getByRole('button', { name: 'Confirm activation', exact: true }).click();
  await expect(page.getByText('1 obligation issued.')).toBeVisible();
  mark('repeat dashboard');
  await page.getByRole('button', { name: 'View collection dashboard' }).click();
  await expect(page.getByLabel('Collection completion')).toHaveAttribute('value', '0.00');
  await page.getByRole('button', { name: 'View First member' }).click();
  await expect(page.getByText(/Obligation \d+ · OVERDUE/)).toBeVisible();
  await page.getByRole('button', { name: 'Back to obligations' }).click();
  await page.getByRole('button', { name: 'Back to collections' }).click();
  mark('original paid dashboard');
  await page.getByRole('button', { name: 'View January fees' }).click();
  await expect(page.getByLabel('Collection completion')).toHaveAttribute('value', '100.00');
  await page.getByRole('button', { name: 'View First member' }).click();
  await expect(page.getByText('Simulated online · ₹10.50')).toBeVisible();
  await page.reload();
  await page.getByRole('button', { name: 'Collections', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Create collection' })).toBeVisible();
  expect(requests).toBe(2);
  expect(duplicateComponentKey).toBe(false);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
});

test('create collection remains clickable while the initial list completes', async ({ page, mark }) => {
  test.skip(process.env.ANVAYA_LIVE_TEST !== '1', 'Requires running backend and PostgreSQL');
  const base = process.env.ANVAYA_PACKAGED_TEST === '1'
    ? `http://127.0.0.1:${process.env.ANVAYA_LOCAL_API_PORT ?? '8080'}` : '';
  const password = `Fictional passphrase ${randomUUID()}`;
  await page.goto(`${base}/register`);
  await page.getByLabel('Display name').fill('Fictional navigation collector');
  await page.getByLabel('Email').fill(`navigation-${randomUUID()}@example.test`);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByText('Account created.')).toBeVisible();
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Your workspace' })).toBeVisible();
  // Use the actual owner-scoped API to seed a single-member roster for this navigation check.
  await page.evaluate(async () => {
    const csrf = (await fetch('/api/v1/auth/csrf').then(response => response.json())).token;
    async function write(path: string, method: string, body?: unknown) {
      const response = await fetch(`/api/v1/${path}`, { method,
        headers: { 'X-CSRF-TOKEN': csrf, ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
        body: body === undefined ? undefined : JSON.stringify(body) });
      if (!response.ok) throw new Error(`Navigation fixture HTTP ${response.status}`);
      return response.status === 204 ? undefined : response.json();
    }
    const group = await write('groups', 'POST', { name: 'Navigation roster' });
    const participant = await write('participants', 'POST', { name: 'Navigation member' });
    await write(`groups/${group.id}/members/${participant.id}`, 'PUT');
  });

  // Release the successful real list response between pointer-down and pointer-up.
  // This forces a layout update at the exact point an actionable button is being clicked.
  let release!: () => void;
  let fetched!: () => void;
  const responseGate = new Promise<void>(resolve => { release = resolve; });
  const responseReady = new Promise<void>(resolve => { fetched = resolve; });
  await page.route('**/api/v1/collections?**', async route => {
    const response = await route.fetch();
    expect(response.status()).toBe(200);
    fetched();
    await responseGate;
    await route.fulfill({ response });
  });
  mark('source group controlled list transition');
  await page.getByRole('button', { name: 'Collections', exact: true }).click();
  await responseReady;
  const create = page.getByRole('button', { name: 'Create collection', exact: true });
  await expect(page.getByText('Loading collections…')).toBeVisible();
  await expect(create).toBeVisible();
  await create.scrollIntoViewIfNeeded();
  const before = (await create.boundingBox())!;
  await page.mouse.move(before.x + before.width / 2, before.y + before.height / 2);
  await page.mouse.down();
  try {
    release();
    await expect(page.getByRole('heading', { name: 'No collections yet' })).toBeVisible();
    const after = (await create.boundingBox())!;
    console.log('Collection action layout diagnostic ' + JSON.stringify({ verticalShift: after.y - before.y,
      beforeHeight: before.height, afterHeight: after.height }));
    expect(Math.abs(after.y - before.y)).toBeLessThanOrEqual(1);
  } finally {
    release();
    await page.mouse.up();
  }
  await expect(page.getByRole('heading', { name: 'Create collection', exact: true })).toBeVisible();
  const source = page.getByLabel('Source group');
  await expect(source.getByRole('option', { name: 'Navigation roster (1 members)' })).toHaveCount(1);
  await source.selectOption({ label: 'Navigation roster (1 members)' });
  await expect(page.getByLabel('Navigation member', { exact: true })).toBeChecked();
});

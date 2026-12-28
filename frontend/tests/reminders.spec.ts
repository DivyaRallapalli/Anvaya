import { expect, test } from '@playwright/test';
import { randomUUID } from 'node:crypto';

test.use({ trace: 'off' });

test('individual reminder preview, copy, fallback and stale authorization', async ({ page, context }) => {
  test.setTimeout(120_000);
  test.skip(process.env.ANVAYA_LIVE_TEST !== '1', 'Requires running backend and PostgreSQL');
  const base = process.env.ANVAYA_PACKAGED_TEST === '1'
    ? `http://127.0.0.1:${process.env.ANVAYA_LOCAL_API_PORT ?? '8080'}` : '';
  const password = `Fictional passphrase ${randomUUID()}`;
  await page.goto(`${base}/register`);
  await page.getByLabel('Display name').fill('Reminder collector');
  await page.getByLabel('Email').fill(`reminder-${randomUUID()}@example.test`);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByText('Account created.')).toBeVisible();
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Your workspace' })).toBeVisible();

  const obligationId = await page.evaluate(async () => {
    const csrf = await fetch('/api/v1/auth/csrf').then(response => response.json());
    async function write(path: string, method: string, body?: unknown) {
      const result = await fetch('/api/v1/' + path, { method,
        headers: { 'X-CSRF-TOKEN': csrf.token, ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
        body: body === undefined ? undefined : JSON.stringify(body) });
      if (!result.ok) throw new Error('Fixture setup failed: ' + result.status);
      return result.json();
    }
    const group = await write('groups', 'POST', { name: 'Reminder roster' });
    const participant = await write('participants', 'POST', { name: 'Reminder payer' });
    await write(`groups/${group.id}/members/${participant.id}`, 'PUT');
    const cycle = await write('collections', 'POST', {
      groupId: group.id, title: 'Reminder cycle', amountPaise: '12345', dueDate: '2020-01-01',
    });
    await write(`collections/${cycle.id}/activate`, 'POST', { reviewedDraftVersion: cycle.draftVersion });
    const obligations = await fetch(`/api/v1/collections/${cycle.id}/obligations`).then(response => response.json());
    return obligations.items[0].id as string;
  });
  await page.getByRole('button', { name: 'Collections', exact: true }).click();
  await page.getByRole('button', { name: 'View Reminder cycle' }).click();
  await page.getByRole('button', { name: 'View Reminder payer' }).click();
  const panel = page.getByRole('region', { name: 'Individual reminder' });
  const prepare = panel.getByRole('button', { name: 'Prepare reminder' });
  const prepareRoute = '**/api/v1/obligations/*/reminder/prepare';
  await page.route(prepareRoute, route => route.abort('failed'), { times: 1 });
  await prepare.focus();
  await prepare.press('Enter');
  await expect(panel.getByRole('alert')).toContainText('The reminder could not be checked');
  await expect(panel.getByRole('button', { name: 'Copy reminder' })).toHaveCount(0);

  let releaseResponse!: () => void;
  const responseGate = new Promise<void>(resolve => { releaseResponse = resolve; });
  await page.route(prepareRoute, async route => {
    const response = await route.fetch();
    await responseGate;
    await route.fulfill({ response });
  }, { times: 1 });
  try {
    await prepare.click();
    await expect(panel.getByRole('status')).toContainText('Checking reminder eligibility');
    await expect(prepare).toBeDisabled();
  } finally {
    releaseResponse();
  }
  await expect(panel.getByText(/Reminder: Please pay ₹123\.45 for Reminder cycle/)).toBeVisible();
  await expect(panel.getByText(/Due date \(IST\): 1 January 2020/)).toBeVisible();
  await context.grantPermissions(['clipboard-read', 'clipboard-write']);
  let authorizations = 0;
  page.on('response', response => {
    if (response.url().endsWith('/reminder/authorize-copy')) authorizations++;
  });
  await panel.getByRole('button', { name: 'Copy reminder' }).click();
  await expect(panel.getByRole('status')).toContainText('Reminder copied');
  expect(await page.evaluate(async () => (await navigator.clipboard.readText()).includes('Reminder cycle'))).toBe(true);

  await page.evaluate(() => {
    Object.defineProperty(navigator.clipboard, 'writeText', {
      configurable: true, value: () => Promise.reject(new Error('Clipboard denied')),
    });
  });
  await panel.getByRole('button', { name: 'Copy reminder' }).click();
  await expect(panel.getByText(/Clipboard copying could not be confirmed/)).toBeVisible();
  await expect(panel.getByLabel('Validated reminder text')).toBeVisible();
  await expect(panel.getByRole('status')).toHaveCount(0);
  await panel.getByRole('button', { name: 'Copy reminder' }).click();
  await expect(panel.getByLabel('Validated reminder text')).toBeVisible();
  expect(authorizations).toBe(3);

  // Regeneration uses the real API between review and final server-side authorization.
  const replaced = await page.evaluate(async id => {
    const csrf = await fetch('/api/v1/auth/csrf').then(response => response.json());
    const current = await fetch(`/api/v1/obligations/${id}/payment-link`).then(response => response.json());
    const response = await fetch(`/api/v1/obligations/${id}/payment-links/${current.id}/regenerate`, {
      method: 'POST', headers: { 'X-CSRF-TOKEN': csrf.token },
    });
    return response.status;
  }, obligationId);
  expect(replaced).toBe(201);
  await panel.getByRole('button', { name: 'Copy reminder' }).click();
  await expect(panel.getByRole('alert')).toContainText('payment link changed');
  await expect(panel.getByLabel('Validated reminder text')).toHaveCount(0);
  await prepare.click();
  await expect(panel.getByRole('button', { name: 'Copy reminder' })).toBeVisible();

  const cancelled = await page.evaluate(async id => {
    const csrf = await fetch('/api/v1/auth/csrf').then(response => response.json());
    const response = await fetch(`/api/v1/obligations/${id}/cancel`, { method: 'POST',
      headers: { 'X-CSRF-TOKEN': csrf.token, 'Content-Type': 'application/json' },
      body: JSON.stringify({ reason: 'Fictional cancellation' }),
    });
    return response.status;
  }, obligationId);
  expect(cancelled).toBe(200);
  await panel.getByRole('button', { name: 'Copy reminder' }).click();
  await expect(panel.getByRole('alert')).toContainText('no longer eligible');
  await page.getByRole('button', { name: 'Refresh financial details' }).click();
  await expect(panel).toHaveCount(0);
  await expect(page.getByText(/Obligation \d+ · CANCELLED/)).toBeVisible();
  expect(await page.evaluate(() => [localStorage, sessionStorage].every(storage =>
    Object.values(storage).every(value => !value.includes('Payment request:'))))).toBe(true);
});

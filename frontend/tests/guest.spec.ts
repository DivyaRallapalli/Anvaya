import { expect, test } from '@playwright/test';
import { randomBytes, randomUUID } from 'node:crypto';

test.use({ trace: 'off' });

test('private guest credential is stripped, memory-only and recoverable by reopening', async ({ page, context }) => {
  const token = randomBytes(32).toString('base64url');
  const base = process.env.ANVAYA_PACKAGED_TEST === '1'
    ? `http://127.0.0.1:${process.env.ANVAYA_LOCAL_API_PORT ?? '8080'}` : '';
  let count = 0;
  let authenticated = false;
  let consoleLeak = false;
  page.on("console", message => { consoleLeak ||= message.text().includes(token); });
  await page.route('**/api/v1/guest/payment-request', async route => {
    count++;
    const headers = await route.request().allHeaders();
    authenticated = headers.authorization === `PaymentLink ${token}` && !headers.cookie;
    expect(await page.evaluate(() => !location.hash)).toBe(true);
    await route.fulfill({ json: {
      collectorDisplayName: 'Fictional collector', participantLabel: 'A. B.', collectionTitle: 'Fictional request',
      amountPaise: '9007199254740993', currency: 'INR', dueDate: '2027-01-20',
      obligationStatus: 'OUTSTANDING', canStartNewAttempt: true, latestAttempt: null, pollAfterSeconds: null,
    } });
  });
  const collectorRequests: string[] = [];
  page.on('request', request => {
    if (request.url().includes('/api/v1/auth/')) collectorRequests.push(new URL(request.url()).pathname);
  });
  const shell = await page.goto(`${base}/pay#${token}`).catch(() => { throw new Error('Opening the fictional guest link failed'); });
  expect(shell?.headers()['cache-control']).toContain('no-store');
  expect(shell?.headers()['referrer-policy']).toBe('no-referrer');
  await expect(page.getByRole('heading', { name: 'Fictional request' })).toBeVisible();
  expect(authenticated).toBe(true);
  await expect(page.getByText('₹9,00,71,99,25,47,409.93')).toBeVisible();
  expect(await page.evaluate(() => !location.hash && localStorage.length === 0 && sessionStorage.length === 0
    && document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  expect((await context.cookies()).length).toBe(0);
  expect(collectorRequests).toHaveLength(0);
  expect(consoleLeak).toBe(false);
  await page.reload();
  await expect(page.getByText('Reopen the original payment link to continue.')).toBeVisible();
  expect(count).toBe(1);
  await page.evaluate(value => { location.hash = value; }, token);
  await expect(page.getByRole('heading', { name: 'Fictional request' })).toBeVisible();
  expect(count).toBe(2);
  await page.goBack();
  await expect(page.getByText('Reopen the original payment link to continue.')).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Fictional request' })).toHaveCount(0);
  await page.unroute('**/api/v1/guest/payment-request');
  await page.route('**/api/v1/guest/payment-request', route => route.fulfill({
    status: 404, contentType: 'application/problem+json', headers: { 'X-Request-ID': randomUUID() },
    body: JSON.stringify({ status: 404, code: 'INVALID_PAYMENT_LINK' }),
  }));
  await page.evaluate(value => { location.hash = value; }, randomBytes(32).toString('base64url'));
  await expect(page.getByText('This payment link is invalid or revoked.')).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Fictional request' })).toHaveCount(0);
  expect(await page.evaluate(() => !location.hash)).toBe(true);
});


test('guest polls recorded pending status and presents timeout without a payment action', async ({ page }) => {
  const token = randomBytes(32).toString('base64url');
  const base = process.env.ANVAYA_PACKAGED_TEST === '1'
    ? `http://127.0.0.1:${process.env.ANVAYA_LOCAL_API_PORT ?? '8080'}` : '';
  let calls = 0;
  const deadline = '2026-12-20T09:15:00Z';
  await page.route('**/api/v1/guest/payment-request', async route => {
    calls++;
    const pending = calls === 1;
    await route.fulfill({ json: {
      collectorDisplayName: 'Fictional collector', participantLabel: 'A.', collectionTitle: 'Pending request',
      amountPaise: '100', currency: 'INR', dueDate: '2027-01-20', obligationStatus: 'OUTSTANDING',
      canStartNewAttempt: !pending, pollAfterSeconds: pending ? 3 : null,
      latestAttempt: { attemptNumber: 1, status: pending ? 'PENDING' : 'FAILED',
        initiatedAt: '2026-12-20T09:10:00Z', deadlineAt: deadline,
        resolvedAt: pending ? null : deadline, failureReason: pending ? null : 'TIMEOUT' },
    } });
  });
  await page.goto(`${base}/pay#${token}`);
  await expect(page.getByText('Attempt 1 · PENDING')).toBeVisible();
  await expect(page.getByText(`Deadline (UTC) ${deadline}`)).toBeVisible();
  await expect(page.getByText('Attempt 1 · FAILED · TIMEOUT')).toBeVisible({ timeout: 7000 });
  await expect(page.getByText(`Deadline (UTC) ${deadline}`)).toBeVisible();
  await expect(page.getByText('No accepted payment')).toBeVisible();
  await expect(page.getByText('Simulated payment initiation is currently unavailable.')).toBeVisible();
  expect(calls).toBe(2);
  expect(await page.evaluate(() => !location.hash && localStorage.length === 0 && sessionStorage.length === 0)).toBe(true);
});

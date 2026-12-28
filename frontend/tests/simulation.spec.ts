import { expect, test } from '@playwright/test';
import { randomUUID } from 'node:crypto';

test.use({ trace: 'off' });

test('failed simulated payment is retried deliberately and reconciled', async ({ page, context }) => {
  test.skip(process.env.ANVAYA_LIVE_TEST !== '1' || process.env.ANVAYA_DEMO_TEST !== '1', 'Requires isolated demo profile and live backend');
  test.setTimeout(90_000);
  const base = process.env.ANVAYA_PACKAGED_TEST === '1' ? `http://127.0.0.1:${process.env.ANVAYA_LOCAL_API_PORT ?? '8080'}` : '';
  const password = `Fictional passphrase ${randomUUID()}`;
  await page.goto(`${base}/register`);
  await page.getByLabel('Display name').fill('Demo collector');
  await page.getByLabel('Email').fill(`simulation-${randomUUID()}@example.test`);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByText('Account created.')).toBeVisible();
  await page.getByLabel('Password', { exact: true }).fill(password);
  const signInResponse = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/auth/sign-in' && response.request().method() === 'POST');
  await page.getByRole('button', { name: 'Sign in' }).click();
  expect((await signInResponse).status()).toBe(200);
  await expect(page.getByRole('heading', { name: 'Your workspace' })).toBeVisible();
  await page.evaluate(async () => {
    const csrf = await fetch('/api/v1/auth/csrf').then(response => response.json());
    async function write(path: string, method: string, body?: unknown) {
      const response = await fetch('/api/v1/' + path, { method,
        headers: { 'X-CSRF-TOKEN': csrf.token, ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
        body: body === undefined ? undefined : JSON.stringify(body) });
      if (!response.ok) throw new Error('Demo fixture setup failed: ' + response.status);
      return response.json();
    }
    const group = await write('groups', 'POST', { name: 'Simulation roster' });
    const member = await write('participants', 'POST', { name: 'Failure Retry' });
    await write(`groups/${group.id}/members/${member.id}`, 'PUT');
    const cycle = await write('collections', 'POST', { groupId: group.id, title: 'Simulation demonstration', amountPaise: '10000', dueDate: '2027-01-20' });
    await write(`collections/${cycle.id}/activate`, 'POST', { reviewedDraftVersion: cycle.draftVersion });
  });
  await page.getByRole('button', { name: 'Collections', exact: true }).click();
  await page.getByRole('button', { name: 'View Simulation demonstration' }).click();
  await page.getByRole('button', { name: 'View Failure Retry' }).click();
  await page.evaluate(() => Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: () => Promise.reject(new Error('Clipboard denied')) } }));
  await page.getByRole('button', { name: 'Copy payment link' }).click();
  const link = await page.getByLabel('Private payment link').inputValue();
  const guest = await context.newPage();
  await guest.goto(`${base}/pay`);
  await guest.evaluate(fragment => { location.hash = fragment; }, new URL(link).hash);
  await expect(guest.getByText('₹100.00', { exact: true })).toBeVisible();
  let submissions = 0;
  await guest.route('**/api/v1/guest/payment-request/attempts', async route => {
    submissions++;
    expect(route.request().postDataJSON()).toEqual({ expectedLatestAttemptNumber: submissions === 1 ? null : 1 });
    if (submissions === 1) {
      const response = await route.fetch();
      expect(response.status()).toBe(202);
      await route.abort('failed');
    } else await route.continue();
  });
  await guest.getByRole('button', { name: 'Start simulated payment' }).click();
  await expect(guest.getByText(/response could not be confirmed/)).toBeVisible();
  await expect(guest.getByText('Attempt 1 · PENDING')).toBeVisible();
  await expect(guest.getByText('Attempt 1 · FAILED · SIMULATED_FAILURE')).toBeVisible({ timeout: 30000 });
  await expect(guest.getByText('No accepted payment')).toBeVisible();
  expect(submissions).toBe(1);
  await guest.getByRole('button', { name: 'Retry simulated payment' }).click();
  await expect(guest.getByText('Attempt 2 · PENDING')).toBeVisible();
  await expect(guest.getByText('Simulated payment successful.')).toBeVisible({ timeout: 30000 });
  await expect(guest.getByText('Paid', { exact: true })).toBeVisible();
  expect(submissions).toBe(2);
  expect(await guest.evaluate(() => !location.hash && localStorage.length === 0 && sessionStorage.length === 0)).toBe(true);
  await guest.close();
  await page.getByRole('button', { name: 'Refresh financial details' }).click();
  await expect(page.getByText('Attempt 2 · SUCCEEDED')).toBeVisible();
  await expect(page.getByText('Attempt 1 · FAILED')).toBeVisible();
  await page.getByRole('button', { name: 'Show delivery history' }).first().click();
  await expect(page.getByText('SUCCESS · FIRST · ACCEPTED_SUCCESS')).toBeVisible();
  await page.getByRole('button', { name: 'Back to obligations' }).click();
  await expect(page.getByLabel('Collection completion')).toHaveAttribute('value', '100.00');
});

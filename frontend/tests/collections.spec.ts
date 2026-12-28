import { expect, test } from '@playwright/test';
import { randomUUID } from 'node:crypto';

test.use({ trace: 'off' });

test('collection review, roster revalidation and activation support exact previews and safe replay', async ({ page, context }) => {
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

  await page.getByRole('button', { name: 'Collections', exact: true }).click();
  await page.getByRole('button', { name: 'Create collection' }).click();
  await page.getByLabel('Source group').selectOption({ label: 'Collection roster (1 members)' });
  await expect(page.getByLabel('First member', { exact: true })).toBeChecked();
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
  await page.getByRole('button', { name: 'Create collection' }).click();
  await page.getByLabel('Source group').selectOption({ label: 'Collection roster (1 members)' });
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
  // Reuse the current roster for a second independent issued cycle.
  await page.unroute('**/api/v1/collections/*/activate');
  await page.getByRole('button', { name: 'Create collection' }).click();
  await page.getByLabel('Source group').selectOption({ label: 'Collection roster (1 members)' });
  await page.getByLabel('Collection title').fill('February fees');
  await page.getByLabel('Amount per participant (INR)').fill('20.00');
  await page.getByLabel('Due date (IST)').fill('2020-02-20');
  await page.getByRole('button', { name: 'Save and preview' }).click();
  await page.getByRole('button', { name: 'Activate collection' }).click();
  await page.getByRole('button', { name: 'Confirm activation', exact: true }).click();
  await expect(page.getByText('1 obligation issued.')).toBeVisible();
  await page.getByRole('button', { name: 'View collection dashboard' }).click();
  await expect(page.getByLabel('Collection completion')).toHaveAttribute('value', '0.00');
  await page.getByRole('button', { name: 'View First member' }).click();
  await expect(page.getByText(/Obligation \d+ · OVERDUE/)).toBeVisible();
  await page.getByRole('button', { name: 'Back to obligations' }).click();
  await page.getByRole('button', { name: 'Back to collections' }).click();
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

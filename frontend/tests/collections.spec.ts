import { expect, test } from '@playwright/test';
import { randomUUID } from 'node:crypto';
import { execFileSync } from 'node:child_process';

test.use({ trace: 'off' });

test('collection review, roster revalidation and activation support exact previews and safe replay', async ({ page, context }) => {
  test.setTimeout(90_000);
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
  let activatedCollectionId = '';
  await page.route('**/api/v1/collections/*/activate', async route => {
    requests++;
    expect(route.request().postDataJSON()).toEqual({ reviewedDraftVersion: '0' });
    if (requests === 1) {
      const response = await route.fetch();
      expect(response.status()).toBe(200);
      const result = await response.json();
      expect(result.replayed).toBe(false);
      activatedCollectionId = result.collectionId;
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
  await expect(guestPage.getByText('Simulated payment initiation is currently unavailable.')).toBeVisible();
  // Initiation is exercised through the approved API in this isolated live test only.
  const started = await guestPage.evaluate(async token => {
    const response = await fetch('/api/v1/guest/payment-request/attempts', {
      method: 'POST', credentials: 'omit', cache: 'no-store',
      headers: { Authorization: `PaymentLink ${token}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ expectedLatestAttemptNumber: null }),
    });
    if (response.status !== 202) throw new Error('Fixture attempt initiation failed: ' + response.status);
    const data = await response.json();
    return { deadline: data.latestAttempt.deadlineAt, number: data.latestAttempt.attemptNumber };
  }, new URL(originalUrl).hash.slice(1));
  expect(started.number).toBe(1);
  await guestPage.reload();
  await expect(guestPage.getByText('Reopen the original payment link to continue.')).toBeVisible();
  await openPrivateLink(originalUrl);
  await expect(guestPage.getByText('Attempt 1 · PENDING')).toBeVisible();
  await expect(guestPage.getByText(`Deadline (UTC) ${started.deadline}`)).toBeVisible();
  await guestPage.close();
  await page.getByRole('button', { name: 'Refresh attempts' }).click();
  await expect(page.getByText('Attempt 1 · PENDING')).toBeVisible();
  await expect(page.getByText(`Deadline (UTC) ${started.deadline}`)).toBeVisible();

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
    await expect(privatePage.getByText('Attempt 1 · PENDING')).toBeVisible();
    await expect(privatePage.getByText(`Deadline (UTC) ${started.deadline}`)).toBeVisible();
    expect(await privatePage.evaluate(() => !location.hash && localStorage.length === 0 && sessionStorage.length === 0)).toBe(true);
    expect((await guestContext.cookies()).length).toBe(0);
  } finally { await guestContext.close(); }
  await page.getByRole('button', { name: 'Back to obligations' }).click();
  await expect(link).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'View First member' })).toBeVisible();

  // Explicitly opt into an isolated PostgreSQL fixture container for read-only lifecycle views.
  // Scope fixture changes to the newly created fictional collector and issued collection.
  const fixtureContainer = process.env.ANVAYA_RECONCILIATION_FIXTURE_CONTAINER;
  if (fixtureContainer) {
    expect(activatedCollectionId).toMatch(/^[1-9][0-9]*$/);
    const scope = `select o.id, o.collector_id, c.amount_paise
      from payment_obligation o join collection_cycle c on c.collector_id=o.collector_id and c.id=o.cycle_id
      join collector a on a.id=o.collector_id
      where c.id=${activatedCollectionId} and a.email='${email}'`;
    const fixture = (sql: string) => execFileSync('docker', ['exec', '-i', fixtureContainer, 'sh', '-c',
      'psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'],
      { input: sql, stdio: ['pipe', 'ignore', 'pipe'] });
    fixture(`insert into payment_record(collector_id,obligation_id,channel,amount_paise,manual_request_id,payment_date,recorded_by,recorded_at)
      select collector_id,id,'MANUAL_CASH',amount_paise,gen_random_uuid(),(now() at time zone 'Asia/Kolkata')::date,collector_id,now() from (${scope}) f;`);
    await page.getByLabel('Obligation status').selectOption('PAID');
    await expect(page.getByLabel('Collection completion')).toHaveAttribute('value', '100.00');
    await page.getByRole('button', { name: 'View First member' }).click();
    await expect(page.getByText('Manual cash · ₹10.50')).toBeVisible();
    await expect(page.getByText('Current link: Available')).toBeVisible();
    await expect(page.getByRole('button', { name: 'Regenerate link' })).toHaveCount(0);
    const statusPage = await context.newPage();
    await statusPage.goto(`${base}/pay`);
    await statusPage.evaluate(fragment => { location.hash = fragment; }, new URL(replacementUrl).hash);
    await expect(statusPage.getByText('PAID', { exact: true })).toBeVisible();
    fixture(`begin;
      update payment_record p set reversed_at=now(),reversed_by=p.collector_id,reversal_reason='Fictional correction'
        from (${scope}) f where p.collector_id=f.collector_id and p.obligation_id=f.id and p.reversed_at is null;
      update payment_obligation o set cancelled_at=now(),cancelled_by=o.collector_id,cancellation_reason='Fictional cancellation'
        from (${scope}) f where o.collector_id=f.collector_id and o.id=f.id;
      commit;`);
    await page.getByRole('button', { name: 'Back to obligations' }).click();
    await page.getByLabel('Obligation status').selectOption('CANCELLED');
    await expect(page.getByText('N/A — No active obligations')).toBeVisible();
    await page.getByRole('button', { name: 'View First member' }).click();
    await expect(page.getByText(/Fictional cancellation/)).toBeVisible();
    await expect(page.getByText('No active payment.')).toBeVisible();
    await expect(page.getByText('Current link: Available')).toBeVisible();
    await expect(page.getByRole('button', { name: 'Regenerate link' })).toHaveCount(0);
    await statusPage.reload();
    await statusPage.evaluate(fragment => { location.hash = fragment; }, new URL(replacementUrl).hash);
    await expect(statusPage.getByText('CANCELLED', { exact: true })).toBeVisible();
    await statusPage.close();
    await page.getByRole('button', { name: 'Back to obligations' }).click();
  }
  await page.getByRole('button', { name: 'Back to collections' }).click();
  await expect(page.getByRole('button', { name: 'View January fees' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Review January fees' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Review December fees' })).toBeVisible();
  await page.reload();
  await page.getByRole('button', { name: 'Collections', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Create collection' })).toBeVisible();
  expect(requests).toBe(2);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
});

import { expect, test } from '@playwright/test';
import { randomUUID } from 'node:crypto';

test.use({ trace: 'off' });

test('manual cash and UPI confirmations reconcile receipts and recover uncertain outcomes', async ({ page, context }) => {
  test.setTimeout(120_000);
  page.setDefaultTimeout(10_000);
  test.skip(process.env.ANVAYA_LIVE_TEST !== '1', 'Requires running backend and PostgreSQL');
  const base = process.env.ANVAYA_PACKAGED_TEST === '1'
    ? `http://127.0.0.1:${process.env.ANVAYA_LOCAL_API_PORT ?? '8080'}` : '';
  const password = `Fictional passphrase ${randomUUID()}`;
  await page.goto(`${base}/register`);
  await page.getByLabel('Display name').fill('Receipt collector');
  await page.getByLabel('Email').fill(`receipt-${randomUUID()}@example.test`);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByText('Account created.')).toBeVisible();
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Your workspace' })).toBeVisible();

  // Create the issued roster through the approved collector API, with fictional data.
  const setup = await page.evaluate(async () => {
    const csrf = await fetch('/api/v1/auth/csrf').then(response => response.json());
    async function write(path: string, method: string, body?: unknown) {
      const result = await fetch('/api/v1/' + path, { method,
        headers: { 'X-CSRF-TOKEN': csrf.token, ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
        body: body === undefined ? undefined : JSON.stringify(body) });
      if (!result.ok) throw new Error('Fixture setup failed: ' + result.status);
      return result.json();
    }
    const group = await write('groups', 'POST', { name: 'Receipt roster' });
    for (const name of ['Cash payer', 'UPI payer', 'Interrupted payer']) {
      const member = await write('participants', 'POST', { name });
      await write(`groups/${group.id}/members/${member.id}`, 'PUT');
    }
    const cycle = await write('collections', 'POST', {
      groupId: group.id, title: 'Receipt cycle', amountPaise: '12345', dueDate: '2020-01-01',
    });
    await write(`collections/${cycle.id}/activate`, 'POST', { reviewedDraftVersion: cycle.draftVersion });
    return true;
  });
  expect(setup).toBe(true);
  async function openPayer(name: string) {
    await page.getByRole('button', { name: 'Collections', exact: true }).click();
    await page.getByRole('button', { name: 'View Receipt cycle' }).click();
    await page.getByRole('button', { name: 'View ' + name }).click();
    await expect(page.getByRole('heading', { name })).toBeVisible();
  }
  await openPayer('Cash payer');
  await expect(page.getByText('No payment records.')).toBeVisible();
  await page.getByRole('button', { name: 'Record manual payment' }).click();
  await expect(page.getByText('Full obligation amount')).toContainText('₹123.45');
  await expect(page.getByRole('button', { name: 'Confirm manual payment' })).toBeDisabled();
  await page.getByLabel('Payment date (IST)').fill('2019-12-01');
  await page.getByLabel('I independently verified receipt', { exact: false }).check();

  // Commit the first actual command but discard its response. Retrying must preserve every immutable field.
  let commandCount = 0;
  let original: unknown;
  let sameCommand = false;
  await page.route('**/api/v1/obligations/*/manual-payments', async route => {
    commandCount++;
    const body = route.request().postDataJSON();
    if (commandCount === 1) {
      original = body;
      const result = await route.fetch();
      expect(result.status()).toBe(201);
      await route.abort('failed');
    } else {
      sameCommand = JSON.stringify(body) === JSON.stringify(original);
      const result = await route.fetch();
      expect(result.status()).toBe(200);
      await route.fulfill({ response: result });
    }
  });
  const confirm = page.getByRole('button', { name: 'Confirm manual payment' });
  await confirm.focus();
  await confirm.press('Enter');
  await expect(page.getByText(/confirmation outcome is uncertain/)).toBeVisible();
  await expect(page.getByLabel('Payment date (IST)')).toBeDisabled();
  await page.getByRole('button', { name: 'Retry same confirmation' }).click();
  await expect(page.getByText('Original payment confirmation retrieved.')).toBeVisible();
  await expect(page.getByText(/Obligation \d+ · PAID/)).toBeVisible();
  expect(commandCount).toBe(2);
  expect(sameCommand).toBe(true);
  await page.unroute('**/api/v1/obligations/*/manual-payments');
  await page.getByRole('button', { name: /^View payment \d+$/ }).click();
  await expect(page.getByRole('region', { name: 'Payment details' })).toContainText('Manual cash');
  await page.getByRole('button', { name: 'Back to obligations' }).click();
  await expect(page.getByLabel('Collection completion')).toHaveAttribute('value', '33.33');

  // Commit a UPI record and lose its identity on reload; the paid history must be retrieved before any new action.
  await page.getByRole('button', { name: 'View UPI payer' }).click();
  await page.getByRole('button', { name: 'Record manual payment' }).click();
  await page.getByLabel('External UPI', { exact: true }).check();
  await page.getByLabel('UPI reference (optional)').fill('  RefReceipt  ');
  await page.getByLabel('I independently verified receipt', { exact: false }).check();
  let upiRequests = 0;
  await page.route('**/api/v1/obligations/*/manual-payments', async route => {
    upiRequests++;
    const result = await route.fetch();
    expect(result.status()).toBe(201);
    await route.abort('failed');
  });
  await page.getByRole('button', { name: 'Confirm manual payment' }).click();
  await expect(page.getByText(/confirmation outcome is uncertain/)).toBeVisible();
  await page.reload();
  await openPayer('UPI payer');
  await expect(page.getByText(/previous confirmation was interrupted/)).toBeVisible();
  await expect(page.getByText(/Obligation \d+ · PAID/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Start new confirmation after review' })).toHaveCount(0);
  await page.getByRole('button', { name: /^View payment \d+$/ }).click();
  await expect(page.getByRole('region', { name: 'Payment details' })).toContainText('UPI reference RefReceipt');
  expect(upiRequests).toBe(1);
  await page.unroute('**/api/v1/obligations/*/manual-payments');
  await page.getByRole('button', { name: 'Back to obligations' }).click();
  await expect(page.getByLabel('Collection completion')).toHaveAttribute('value', '66.67');

  // A request interrupted before receipt is also reconciled by reading history after reload.
  await page.getByRole('button', { name: 'View Interrupted payer' }).click();
  await page.getByRole('button', { name: 'Record manual payment' }).click();
  await page.getByLabel('I independently verified receipt', { exact: false }).check();
  let lostIdentity = '';
  await page.route('**/api/v1/obligations/*/manual-payments', async route => {
    lostIdentity = route.request().postDataJSON().manualRequestId;
    await route.abort('failed');
  });
  await page.getByRole('button', { name: 'Confirm manual payment' }).click();
  await expect(page.getByText(/confirmation outcome is uncertain/)).toBeVisible();
  await page.reload();
  await openPayer('Interrupted payer');
  await expect(page.getByText('No payment records.')).toBeVisible();
  await expect(page.getByText(/previous confirmation was interrupted/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Confirm manual payment' })).toHaveCount(0);
  await page.unroute('**/api/v1/obligations/*/manual-payments');
  await page.getByRole('button', { name: 'Start new confirmation after review' }).click();
  await expect(page.getByRole('button', { name: 'Confirm manual payment' })).toBeDisabled();
  await page.getByLabel('External UPI', { exact: true }).check();
  await page.getByLabel('UPI reference (optional)').fill('RefReceipt');
  await page.getByLabel('I independently verified receipt', { exact: false }).check();
  let newIdentity = false;
  await page.route('**/api/v1/obligations/*/manual-payments', async route => {
    newIdentity = route.request().postDataJSON().manualRequestId !== lostIdentity;
    await route.continue();
  });
  await page.getByRole('button', { name: 'Confirm manual payment' }).click();
  await expect(page.getByText('This UPI reference is already associated with an active payment.')).toBeVisible();
  expect(newIdentity).toBe(true);
  await expect(page.getByText('No payment records.')).toBeVisible();
  await page.getByRole('button', { name: 'Record manual payment' }).click();
  await page.getByLabel('Cash', { exact: true }).check();
  await page.getByLabel('I independently verified receipt', { exact: false }).check();
  await page.getByRole('button', { name: 'Confirm manual payment' }).click();
  await expect(page.getByText('Manual payment recorded.')).toBeVisible();
  await page.getByRole('button', { name: 'Back to obligations' }).click();
  await expect(page.getByLabel('Collection completion')).toHaveAttribute('value', '100.00');
  // Correct the original UPI receipt and restore overdue status.
  await page.getByRole('button', { name: 'View UPI payer' }).click();
  await expect(page.getByRole('button', { name: 'Cancel obligation' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Reverse manual payment' }).click();
  await expect(page.getByText('Reversal corrects Anvaya’s records. It does not transfer or refund funds.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Confirm reversal' })).toBeDisabled();
  await page.getByLabel('Reversal reason').fill('Wrong participant');
  await page.getByLabel('I confirm this payment record should be reversed.').check();
  await page.getByRole('button', { name: 'Confirm reversal' }).focus();
  await page.getByRole('button', { name: 'Confirm reversal' }).press('Enter');
  await expect(page.getByText('Manual payment reversed.')).toBeVisible();
  await expect(page.getByText(/Obligation \d+ · OVERDUE/)).toBeVisible();
  await page.getByRole('button', { name: /^View payment \d+$/ }).click();
  await expect(page.getByRole('region', { name: 'Payment details' })).toContainText('Wrong participant');
  await expect(page.getByRole('region', { name: 'Payment details' })).toContainText('UPI reference RefReceipt');
  await expect(page.getByRole('button', { name: 'Reverse manual payment' })).toHaveCount(0);

  const obligationId = (await page.getByText(/Obligation \d+ · OVERDUE/).textContent())?.match(/Obligation (\d+)/)?.[1];
  expect(!!obligationId).toBe(true);
  const privateUrl = await page.evaluate(async id => {
    const response = await fetch('/api/v1/obligations/' + id + '/payment-link');
    if (!response.ok) throw new Error('Link retrieval failed');
    return (await response.json()).shareUrl as string;
  }, obligationId);
  const guest = await context.newPage();
  async function reopenGuest() {
    await guest.goto(privateUrl).catch(() => { throw new Error('Opening the fictional guest link failed'); });
    await expect(guest.getByRole('heading', { name: 'Receipt cycle' })).toBeVisible();
  }
  await reopenGuest();
  await expect(guest.getByText('OVERDUE', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Cancel obligation' }).click();
  await expect(page.getByText(/Cancellation is irreversible/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Confirm cancellation' })).toBeDisabled();
  await page.getByLabel('Cancellation reason').fill('  ');
  await page.getByLabel('I understand cancellation is irreversible and confirm cancellation.').check();
  await page.getByRole('button', { name: 'Confirm cancellation' }).click();
  await expect(page.getByText('Enter a nonblank reason of 1–500 characters.')).toBeVisible();
  await page.getByLabel('Cancellation reason').fill('Mistaken obligation');
  await page.getByRole('button', { name: 'Confirm cancellation' }).click();
  await expect(page.getByText('Obligation cancelled.')).toBeVisible();
  await expect(page.getByText(/Obligation \d+ · CANCELLED/)).toBeVisible();
  await expect(page.getByText(/Cancelled .*Mistaken obligation/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Cancel obligation' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Record manual payment' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Regenerate link' })).toHaveCount(0);
  await reopenGuest();
  await expect(guest.getByText('CANCELLED', { exact: true })).toBeVisible();
  await expect(guest.getByText('Mistaken obligation')).toHaveCount(0);
  await guest.close();
  await page.getByRole('button', { name: 'Back to obligations' }).click();
  await expect(page.getByLabel('Collection completion')).toHaveAttribute('value', '100.00');

  // A mistaken cancellation has no undo. Issue a new cycle for that participant and reuse the released reference.
  await page.evaluate(async id => {
    const csrf = await fetch('/api/v1/auth/csrf').then(response => response.json());
    const old = await fetch('/api/v1/obligations/' + id).then(response => response.json());
    const cycle = await fetch('/api/v1/collections/' + old.collectionId).then(response => response.json());
    async function write(path: string, body: unknown) {
      const response = await fetch('/api/v1/' + path, { method: 'POST',
        headers: { 'X-CSRF-TOKEN': csrf.token, 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
      if (!response.ok) throw new Error('Replacement cycle setup failed: ' + response.status);
      return response.json();
    }
    const replacement = await write('collections', { groupId: cycle.groupId, title: 'Replacement receipt cycle',
      amountPaise: old.amountPaise, dueDate: '2099-01-01', participantIds: [old.participantId] });
    await write('collections/' + replacement.id + '/activate', { reviewedDraftVersion: replacement.draftVersion });
  }, obligationId);
  await page.getByRole('button', { name: 'Back to collections' }).click();
  await page.getByRole('button', { name: 'View Replacement receipt cycle' }).click();
  await page.getByRole('button', { name: 'View UPI payer' }).click();
  await expect(page.getByText(/Obligation \d+ · OUTSTANDING/)).toBeVisible();
  await page.getByRole('button', { name: 'Record manual payment' }).click();
  await page.getByLabel('External UPI', { exact: true }).check();
  await page.getByLabel('UPI reference (optional)').fill('RefReceipt');
  await page.getByLabel('I independently verified receipt', { exact: false }).check();
  await page.getByRole('button', { name: 'Confirm manual payment' }).click();
  await expect(page.getByText('Manual payment recorded.')).toBeVisible();
  await expect(page.getByText(/Obligation \d+ · PAID/)).toBeVisible();
  // A competing correction commits before this browser receives its response.
  await page.getByRole('button', { name: 'Reverse manual payment' }).click();
  await page.getByLabel('Reversal reason').fill('Correct replacement receipt');
  await page.getByLabel('I confirm this payment record should be reversed.').check();
  await page.route('**/api/v1/obligations/*/payments/*/reverse', async route => {
    const committed = await route.fetch();
    expect(committed.status()).toBe(200);
    const conflict = await route.fetch();
    expect(conflict.status()).toBe(409);
    await route.fulfill({ response: conflict });
  });
  await page.getByRole('button', { name: 'Confirm reversal' }).click();
  await expect(page.getByText('This payment has already been reversed.')).toBeVisible();
  await expect(page.getByText(/Obligation \d+ · OUTSTANDING/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Reverse manual payment' })).toHaveCount(0);
  await page.unroute('**/api/v1/obligations/*/payments/*/reverse');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});

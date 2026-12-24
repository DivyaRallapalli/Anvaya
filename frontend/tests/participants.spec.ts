import { expect, test } from '@playwright/test';
import { randomUUID } from 'node:crypto';

test.use({ trace: 'off' });

test('participant creation, details, editing and persistence', async ({ page }) => {
  test.skip(process.env.ANVAYA_LIVE_TEST !== '1', 'Requires running backend and PostgreSQL');
  const base = process.env.ANVAYA_PACKAGED_TEST === '1'
    ? `http://127.0.0.1:${process.env.ANVAYA_LOCAL_API_PORT ?? '8080'}` : '';
  const email = `directory-${randomUUID()}@example.test`;
  const password = `Fictional passphrase ${randomUUID()}`;
  await page.goto(`${base}/register`);
  await page.getByLabel('Display name').fill('Fictional collector');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByText('Account created.')).toBeVisible();
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Participants', exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Add participant' }).click();
  await page.getByRole('button', { name: 'Save participant' }).click();
  await expect(page.getByLabel('Name', { exact: true })).toHaveAttribute('aria-invalid', 'true');
  await page.getByLabel('Name', { exact: true }).fill('Fictional participant');
  await page.getByLabel('Contact email (optional)').fill('fictional@example.test');
  await page.getByLabel('Contact phone (optional)').fill('+1 555 010 0000');
  await page.getByRole('button', { name: 'Save participant' }).click();
  await expect(page.getByText('Participant created.')).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Fictional participant' })).toBeVisible();
  await page.getByRole('button', { name: 'Back to directory' }).click();
  await page.getByRole('button', { name: 'Fictional participant' }).click();
  await page.getByRole('button', { name: 'Edit participant' }).click();
  await page.getByLabel('Name', { exact: true }).fill('Edited participant');
  await page.getByLabel('Contact email (optional)').fill('');
  await page.getByLabel('Contact phone (optional)').fill('');
  await page.getByRole('button', { name: 'Save participant' }).click();
  await expect(page.getByText('Participant updated.')).toBeVisible();
  await expect(page.getByText('Not provided')).toHaveCount(2);
  await page.reload();
  await page.getByRole('button', { name: 'Edited participant' }).click();
  await expect(page.getByRole('heading', { name: 'Edited participant' })).toBeVisible();
  await expect(page.getByText('Not provided')).toHaveCount(2);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
});

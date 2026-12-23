import { expect, test } from '@playwright/test';
import { randomUUID } from 'node:crypto';

// Authentication requests contain ephemeral fictional credentials; keep browser traces off.
test.use({ trace: 'off' });

test('collector onboarding, workspace entry, sign-out and expiry recovery', async ({ page }) => {
  test.skip(process.env.ANVAYA_LIVE_TEST !== '1', 'Requires running backend and PostgreSQL');
  const email = `collector-${randomUUID()}@example.test`;
  const password = `Fictional passphrase ${randomUUID()}`;
  const base = process.env.ANVAYA_PACKAGED_TEST === '1'
    ? `http://127.0.0.1:${process.env.ANVAYA_LOCAL_API_PORT ?? '8080'}` : '';
  await page.goto(`${base}/workspace`);
  await expect(page.getByRole('heading', { name: 'Sign in to Anvaya' })).toBeVisible();
  await expect(page.getByRole('status').filter({ hasText: 'Your session has ended' })).toBeVisible();
  await page.getByRole('link', { name: 'Create an account' }).click();
  await expect(page.getByRole('heading', { name: 'Create your account' })).toBeVisible();
  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Anvaya home' })).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(page.getByLabel('Display name')).toBeFocused();
  await page.getByLabel('Display name').fill('Fictional collector');
  await page.getByLabel('Email').fill(email.toUpperCase());
  await page.getByLabel('Password', { exact: true }).fill('short');
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('alert')).toContainText('Choose a password');
  await expect(page.getByLabel('Password', { exact: true })).toHaveAttribute('aria-invalid', 'true');
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Account created' })).toBeVisible();
  await expect(page.getByLabel('Email')).toHaveValue(email);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Your workspace' })).toBeVisible();
  await expect(page.getByText('Welcome, Fictional collector.')).toBeVisible();
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Your workspace' })).toBeVisible();
  expect(await page.evaluate(() => localStorage.length === 0 && sessionStorage.length === 0)).toBe(true);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'You have signed out' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Sign in' })).toBeEnabled();
  await page.goto(`${base}/workspace`);
  await expect(page.getByRole('status').filter({ hasText: 'Your session has ended' })).toBeVisible();
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Your workspace' })).toBeVisible();
  // Simulate invalidation in another tab without exposing the CSRF credential to test output.
  const invalidated = await page.evaluate(async () => {
    const response = await fetch('/api/v1/auth/csrf', { credentials: 'same-origin' });
    const { token } = await response.json();
    const result = await fetch('/api/v1/auth/sign-out', { method: 'POST', headers: { 'X-CSRF-TOKEN': token }, credentials: 'same-origin' });
    return result.status;
  });
  expect(invalidated).toBe(204);
  await page.reload();
  await expect(page.getByRole('status').filter({ hasText: 'Your session has ended' })).toBeVisible();
});

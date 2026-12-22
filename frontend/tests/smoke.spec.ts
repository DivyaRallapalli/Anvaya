import { expect, test } from '@playwright/test';

test('application shell is responsive and keyboard accessible', async ({ page }) => {
  await page.goto('/');
  await expect(page).toHaveTitle('Anvaya');
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Collections, made clearer.');
  await expect(page.getByRole('main')).toContainText('Engineering preview');
  await page.keyboard.press('Tab');
  const home = page.getByRole('link', { name: 'Anvaya home' });
  await expect(home).toBeFocused();
  await expect(home).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
});

test('development proxy reaches the local backend', async ({ request }) => {
  test.skip(process.env.ANVAYA_LIVE_TEST !== '1', 'Requires running backend and PostgreSQL');
  const health = await request.get('/actuator/health');
  expect(health.ok()).toBe(true);
  expect(await health.json()).toEqual({ status: 'UP' });
  const unknown = await request.get('/api/v1/unknown');
  expect(unknown.status()).toBe(403);
  expect(unknown.headers()['cache-control']).toContain('no-store');
  const problem = await unknown.json();
  expect(problem.code).toBe('FORBIDDEN');
  expect(problem.requestId).toBe(unknown.headers()['x-request-id']);
});

test('packaged Spring Boot shell loads same-origin assets under CSP', async ({ page }) => {
  test.skip(process.env.ANVAYA_PACKAGED_TEST !== '1', 'Requires the running combined Spring Boot artifact');
  const response = await page.goto(`http://127.0.0.1:${process.env.ANVAYA_LOCAL_API_PORT ?? '8080'}/`);
  expect(response?.status()).toBe(200);
  expect(response?.headers()['content-security-policy']).toContain("script-src 'self'");
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Collections, made clearer.');
});

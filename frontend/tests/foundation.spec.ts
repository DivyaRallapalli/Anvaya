import { expect, test } from '@playwright/test';
import { boundedInteger, canonicalUuid, decimalToPaise, exactInteger, formatInr, istToday, istDate, utcInstant, completionPercent, paiseToDecimal } from '../src/precision';

test('exact integer and paise boundaries', () => {
  expect(boundedInteger('9007199254740993')).toBe(9007199254740993n);
  expect(boundedInteger('9223372036854775807')).toBe(9223372036854775807n);
  expect(boundedInteger('0', false)).toBe(0n);
  expect(exactInteger('4611686018427387903500')).toBe(4611686018427387903500n);
  for (const value of ['01', '-1', '1.0', '1e2', '1\n', '9223372036854775808', 1, null]) {
    expect(() => boundedInteger(value)).toThrow();
  }
  for (const amount of ['0', '1', '50000', '9007199254740993', '9223372036854775807', '4611686018427387903500']) {
    expect(decimalToPaise(paiseToDecimal(amount))).toBe(amount);
  }
  expect(formatInr('123456789')).toBe('₹12,34,567.89');
  expect(formatInr('9223372036854775807')).toBe('₹92,23,37,20,36,85,47,758.07');
  expect(istToday(new Date('2026-12-21T18:30:00Z'))).toBe('2026-12-22');
  expect(istDate('2024-02-29')).toBe('2024-02-29');
  expect(() => istDate('2026-02-29')).toThrow();
  expect(utcInstant('2026-12-21T18:30:00.123456789Z')).toBe('2026-12-21T18:30:00.123456789Z');
  expect(() => utcInstant('2026-12-21T18:30:00+00:00')).toThrow();
  expect(completionPercent('1', '32')).toBe('3.13');
  expect(completionPercent('0', '0')).toBeNull();
  expect(() => canonicalUuid('1-1-1-1-1')).toThrow();
});

test('accessible form, loading and validation feedback', async ({ page }) => {
  let respond!: () => void;
  const waiting = new Promise<void>(resolve => { respond = resolve; });
  await page.route('**/api/v1/fixture', async route => {
    expect(route.request().headers()['x-csrf-token']).toBe('fixture-csrf');
    await waiting;
    await route.fulfill({ status: 422, contentType: 'application/problem+json',
      headers: { 'X-Request-ID': 'ca865a94-b4b3-4103-8847-c280807b9478' },
      json: { type: 'https://anvaya.example/problems/validation-failed', title: 'Validation failed', status: 422, code: 'VALIDATION_FAILED', requestId: 'ca865a94-b4b3-4103-8847-c280807b9478',
        errors: [{ field: 'name', code: 'INVALID_VALUE', message: 'Enter a valid name.' }] } });
  });
  await page.goto('/tests/fixtures/ui.html');
  await page.keyboard.press('Tab');
  await page.keyboard.press('Tab');
  await expect(page.getByLabel('Name')).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(page.getByRole('button', { name: 'Submit' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('status')).toHaveText('Loading…');
  await expect(page.getByRole('button')).toBeDisabled();
  respond();
  await expect(page.getByRole('alert')).toHaveText('Request failed');
  await expect(page.getByLabel('Name')).toHaveAttribute('aria-invalid', 'true');
  await expect(page.getByLabel('Name')).toHaveAccessibleDescription('Required Enter a valid name.');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
});

test('session expiry, network failure, successful response and no retry', async ({ page }) => {
  let requests = 0;
  await page.route('**/api/v1/fixture', async route => {
    requests++;
    if (requests === 1) await route.abort();
    else if (requests === 2) await route.fulfill({ status: 401, contentType: 'application/problem+json',
      headers: { 'X-Request-ID': 'ca865a94-b4b3-4103-8847-c280807b9478' },
      json: { type: 'https://anvaya.example/problems/authentication-required', title: 'Authentication required', status: 401, code: 'AUTHENTICATION_REQUIRED', requestId: 'ca865a94-b4b3-4103-8847-c280807b9478' } });
    else if (requests === 3) await route.fulfill({ json: { result: 'ok' } });
    else await route.fulfill({ json: { result: 1 } });
  });
  await page.goto('/tests/fixtures/ui.html');
  const submit = page.getByRole('button');
  await submit.click();
  await expect(page.getByRole('alert')).toHaveText('Request failed');
  expect(requests).toBe(1);
  await submit.click();
  await expect(page.getByRole('alert')).toHaveText('Session expired');
  await submit.click();
  await expect(page.getByRole('status')).toHaveText('Complete');
  expect(requests).toBe(3);
  await submit.click();
  await expect(page.getByRole('alert')).toHaveText('Request failed');
  expect(requests).toBe(4);
});

import { defineConfig, devices } from '@playwright/test';

const port = process.env.ANVAYA_LOCAL_UI_PORT ?? '5173';
if (!/^[0-9]{1,5}$/.test(port) || Number(port) < 1 || Number(port) > 65535) throw new Error('Invalid local UI port');
const baseURL = `http://127.0.0.1:${port}`;

export default defineConfig({
  testDir: './tests',
  forbidOnly: !!process.env.CI,
  retries: process.env.CI ? 1 : 0,
  reporter: 'list',
  use: { baseURL, trace: 'retain-on-failure' },
  projects: [
    { name: 'desktop', use: { ...devices['Desktop Chrome'] } },
    { name: 'mobile', use: { ...devices['Pixel 7'] } },
  ],
  webServer: {
    command: `npm run dev -- --port ${port}${port !== '5173' ? ' --bypass-lock' : ''}`,
    url: baseURL,
    reuseExistingServer: !process.env.CI,
  },
});

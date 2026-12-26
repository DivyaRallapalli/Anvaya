import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

const apiPort = process.env.ANVAYA_LOCAL_API_PORT ?? '8080';
const managementPort = process.env.ANVAYA_LOCAL_MANAGEMENT_PORT ?? '8081';
const uiPort = process.env.ANVAYA_LOCAL_UI_PORT;
for (const port of [apiPort, managementPort, uiPort]) {
  if (port !== undefined && (!/^[0-9]{1,5}$/.test(port) || Number(port) < 1 || Number(port) > 65535)) {
    throw new Error('Invalid local port');
  }
}

export default defineConfig({
  plugins: [react()],
  cacheDir: uiPort ? `node_modules/.vite-${uiPort}` : undefined,
  server: {
    headers: { "Referrer-Policy": "no-referrer", "Cache-Control": "no-store" },
    proxy: {
      // Preserve the browser Host so the backend can validate the Vite origin without trusting forwarded headers.
      '/api': { target: `http://127.0.0.1:${apiPort}`, changeOrigin: false },
      // Development-only probe of the separate local management listener.
      '^/actuator/health$': `http://127.0.0.1:${managementPort}`,
    },
  },
});

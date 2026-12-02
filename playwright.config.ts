import { defineConfig, devices } from '@playwright/test';
import type { MobileOptions } from './tests/e2e/mobile/helpers';

// E2E runs the production build in fake-core mode (no __TAURI_INTERNALS__ in plain Chromium).
// QUIRE_E2E_PORT builds into its own dist folder so two runs (two agents) never share a server.
const port = Number(process.env.QUIRE_E2E_PORT ?? 4173);
const own = process.env.QUIRE_E2E_PORT ? ` --outDir dist-e2e-${port}` : '';
// The mobile shell (tests/e2e/mobile) runs in its own projects: the app boots it with `?form=phone|tablet`.
const mobile = /[\\/]mobile[\\/].*\.spec\.ts$/;
// The engine touch specs (touch-*.spec.ts, on harness pages) run once, under the phone project.
const touchSpecs = /[\\/]touch-[^\\/]*\.spec\.ts$/;
const touch = { ...devices['Desktop Chrome'], hasTouch: true };
export default defineConfig<MobileOptions>({
  testDir: 'tests/e2e',
  fullyParallel: true,
  reporter: 'list',
  use: { baseURL: `http://localhost:${port}`, trace: 'retain-on-failure' },
  projects: [
    { name: 'chromium', testIgnore: [mobile, touchSpecs], use: { ...devices['Desktop Chrome'] } },
    { name: 'phone', testMatch: [mobile, touchSpecs], use: { ...touch, viewport: { width: 412, height: 915 }, deviceScaleFactor: 2, isMobile: true, form: 'phone' } },
    { name: 'tablet-landscape', testMatch: mobile, use: { ...touch, viewport: { width: 1280, height: 800 }, form: 'tablet' } },
    { name: 'tablet-portrait', testMatch: mobile, use: { ...touch, viewport: { width: 800, height: 1280 }, form: 'tablet' } },
  ],
  webServer: {
    command: `npx vite build${own} && npx vite preview${own} --port ${port}`,
    url: `http://localhost:${port}`,
    reuseExistingServer: !process.env.CI && !process.env.QUIRE_E2E_PORT,
    timeout: 180_000,
  },
});

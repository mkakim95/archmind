import { defineConfig, devices } from '@playwright/test'

const baseURL = process.env.ARCHMIND_BASE_URL?.trim() || 'http://127.0.0.1:8080/archmind/'
const useInstalledChrome = process.env.PLAYWRIGHT_CHANNEL?.trim() === 'chrome'

export default defineConfig({
  testDir: './e2e',
  outputDir: '../target/playwright-results',
  fullyParallel: false,
  forbidOnly: Boolean(process.env.CI),
  retries: process.env.CI ? 1 : 0,
  workers: 1,
  reporter: [
    ['list'],
    ['html', { outputFolder: '../target/playwright-report', open: 'never' }],
  ],
  timeout: 30_000,
  expect: {
    timeout: 10_000,
  },
  use: {
    baseURL,
    serviceWorkers: 'block',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [
    {
      name: useInstalledChrome ? 'installed-chrome' : 'chromium',
      use: {
        ...devices['Desktop Chrome'],
        ...(useInstalledChrome ? { channel: 'chrome' as const } : {}),
      },
    },
  ],
})

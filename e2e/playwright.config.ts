import { defineConfig } from '@playwright/test'

// 構成ごとに java プロセスを起動するため、直列で実行する。
export default defineConfig({
  testDir: 'tests',
  globalSetup: './helpers/global-setup.ts',
  workers: 1,
  fullyParallel: false,
  timeout: 60_000,
  expect: { timeout: 10_000 },
  reporter: [['list']],
  use: {
    browserName: 'chromium',
    trace: 'retain-on-failure',
  },
})

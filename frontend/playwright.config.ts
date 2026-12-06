import { defineConfig, devices } from '@playwright/test'

// 端到端测试：起本地 vite dev server（后端未启动时页面骨架仍可渲染）。
// 多人同机并行：KB_E2E_FRONT_ORIGIN / KB_E2E_API_ORIGIN 可覆盖端点（helpers.ts 同步），默认不变。
const frontOrigin = process.env.KB_E2E_FRONT_ORIGIN ?? 'http://localhost:5173'
const frontPort = Number(new URL(frontOrigin).port) || 5173

export default defineConfig({
  testDir: './e2e',
  timeout: 30000,
  workers: 1,
  use: {
    baseURL: frontOrigin,
    trace: 'on-first-retry',
  },
  webServer: {
    command: `pnpm dev -- --port ${frontPort} --strictPort`,
    url: frontOrigin,
    reuseExistingServer: !process.env.CI,
    timeout: 60000,
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
})

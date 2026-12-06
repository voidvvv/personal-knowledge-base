import { defineConfig, devices } from '@playwright/test'

// 端到端测试：webServer 自动起本地 vite dev server（后端未启动时页面骨架仍可渲染）。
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
    // pnpm 下不能写 `pnpm dev -- --port`：pnpm 把 `--` 字面透传给 vite，端口参数被忽略、
    // 前端落到 5173（docs/04 22.7 记录的坑，2026-12-07 修复）。pnpm 无需 `--`，
    // 后续参数原样给 vite，--port/--strictPort 生效，按 KB_E2E_FRONT_ORIGIN 指定端口自起。
    command: `pnpm dev --port ${frontPort} --strictPort`,
    url: frontOrigin,
    reuseExistingServer: !process.env.CI,
    timeout: 60000,
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
})

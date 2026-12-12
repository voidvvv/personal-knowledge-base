/**
 * 登录页纯合成截图（只拍未登录的登录界面，不登录、不读取任何后端数据）。
 *
 * 运行前提：本地 `vite --mode remote` 已在 http://127.0.0.1:5179 运行；
 * 不需要也禁止注入真实凭据。产出仅含界面像素，不含账号、文档、备忘或验收明细。
 */
import { chromium } from '@playwright/test'
import { mkdirSync, readFileSync, statSync } from 'node:fs'
import { resolve } from 'node:path'

const BASE = process.env.KB_SHOT_BASE ?? 'http://127.0.0.1:5179'
const OUT_DIR = resolve('..', 'docs', 'screenshots')
const TIMEOUT = 60_000

mkdirSync(OUT_DIR, { recursive: true })

function assertShot(path) {
  const size = statSync(path).size
  if (size < 5_000) throw new Error(`截图过小或未生成：${path} (${size} bytes)`)
  if (readFileSync(path).length !== size) throw new Error(`截图读回不一致：${path}`)
  console.log(`screenshot ok ${path} ${size} bytes`)
}

async function shoot(browser, label, contextOptions, file) {
  const context = await browser.newContext({ locale: 'zh-CN', ...contextOptions })
  const page = await context.newPage()
  const errors = []
  page.on('pageerror', (error) => errors.push(`${label}: ${error.message}`))
  await page.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded' })
  await page.getByRole('heading', { name: '欢迎回来' }).waitFor({ timeout: TIMEOUT })
  await page.waitForTimeout(250)
  const path = resolve(OUT_DIR, file)
  await page.screenshot({ path, fullPage: false })
  assertShot(path)
  await context.close()
  if (errors.length > 0) throw new Error(errors.join('\n'))
}

const browser = await chromium.launch()
try {
  await shoot(browser, 'desktop', { viewport: { width: 1440, height: 900 } }, '10-登录页-桌面.png')
  await shoot(
    browser,
    'mobile',
    {
      viewport: { width: 390, height: 844 },
      deviceScaleFactor: 2,
      isMobile: true,
      hasTouch: true,
    },
    '11-登录页-移动端.png',
  )
  await shoot(
    browser,
    'dark',
    { viewport: { width: 1440, height: 900 }, colorScheme: 'dark' },
    '12-登录页-深色.png',
  )
} finally {
  await browser.close()
}
console.log('synthetic login screenshots OK')

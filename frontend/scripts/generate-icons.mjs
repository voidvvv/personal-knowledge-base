/**
 * 生成主屏幕图标（19.5 / FR-K13）：按 16.13.7 品牌标图样出三张 PNG。
 * 用法（frontend/ 目录）：node scripts/generate-icons.mjs
 * 前提：@playwright/test 的 chromium 已装（README：corepack pnpm exec playwright install chromium）。
 * 产出（frontend/public/）：icon-192.png、icon-512.png（清单用）、apple-touch-icon.png（180px，
 * index.html 的 apple-touch-icon link 引入）。仓库只放这三张成图，脚本可随时重跑覆盖。
 * 图样：135° 靛紫渐变满幅方块 + 居中白色「知」字 700——即 16.13.7 的品牌标；
 * 色值取 16.13.2 明亮主题令牌（primary #5b48e8 → primary-2 #7c4ef0），明暗主题共用这一张。
 * 满幅不预圆角：系统启动器 / iOS 会自行加圆角遮罩，预圆角会在遮罩外露白边。
 * 脚本只起本地 chromium 渲染内联 HTML 并截图，不联网、不读密钥。
 */
import { chromium } from '@playwright/test'
import { resolve } from 'node:path'

const BRAND = {
  primary: '#5b48e8',
  primary2: '#7c4ef0',
  glyph: '知',
}

const ICONS = [
  { file: 'icon-192.png', px: 192 },
  { file: 'icon-512.png', px: 512 },
  { file: 'apple-touch-icon.png', px: 180 },
]

const browser = await chromium.launch()
const page = await browser.newPage({ viewport: { width: 512, height: 512 }, deviceScaleFactor: 1 })
for (const icon of ICONS) {
  const px = icon.px
  const html = [
    '<!doctype html>',
    '<html><head><meta charset="utf-8"><style>',
    'html, body { margin: 0; background: transparent; }',
    `#icon { width: ${px}px; height: ${px}px; margin: 0;`,
    `  background: linear-gradient(135deg, ${BRAND.primary} 0%, ${BRAND.primary2} 100%);`,
    `  color: #ffffff; display: flex; align-items: center; justify-content: center;`,
    `  font-size: ${Math.round(px * 0.5)}px; font-weight: 700;`,
    '  font-family: "Microsoft YaHei UI", "PingFang SC", "Noto Sans SC", sans-serif;',
    '  line-height: 1; }',
    '</style></head>',
    `<body><div id="icon">${BRAND.glyph}</div></body></html>`,
  ].join('\n')
  await page.setContent(html, { waitUntil: 'load' })
  await page.locator('#icon').screenshot({
    path: resolve('public', icon.file),
    omitBackground: true,
    animations: 'disabled',
  })
}
await browser.close()
console.log(`生成完成：${ICONS.map((icon) => `public/${icon.file}`).join('、')}`)

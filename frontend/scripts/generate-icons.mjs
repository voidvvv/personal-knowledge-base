/**
 * 生成标签页 / 主屏幕图标（19.5 / FR-K13）。
 * 用法（frontend/ 目录）：node scripts/generate-icons.mjs
 * 前提：@playwright/test 的 chromium 已装（README：corepack pnpm exec playwright install chromium）。
 * 源图：src/assets/app-icon-1024.png —— Sol 生成并选定的 A 案
 *      （靛紫底 #5b48e8、白色翻开的书 + 四角星），1024×1024。
 *      源图是唯一真源：重跑本脚本只会从它出图，不会再回到旧的「知」字图。
 * 产出（frontend/public/）：
 *   icon-192.png、icon-512.png（manifest 用）
 *   apple-touch-icon.png（180px，index.html 的 apple-touch-icon link 引入）
 *   favicon.ico（16/32/48 三档 PNG 载荷，index.html 的 rel=icon 引入）
 * 满幅不预圆角：系统启动器 / iOS 会自行加圆角遮罩，预圆角会在遮罩外露白边。
 * 脚本只起本地 chromium 渲染源图并截图，不联网、不读密钥。
 */
import { chromium } from '@playwright/test';
import { readFile, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';

const SOURCE = resolve('src/assets/app-icon-1024.png');
const ICONS = [
  { file: 'icon-192.png', px: 192 },
  { file: 'icon-512.png', px: 512 },
  { file: 'apple-touch-icon.png', px: 180 },
];
const FAVICON_SIZES = [16, 32, 48];

const source = await readFile(SOURCE);
const sourceUrl = `data:image/png;base64,${source.toString('base64')}`;

const browser = await chromium.launch();
const page = await browser.newPage({
  viewport: { width: 1024, height: 1024 },
  deviceScaleFactor: 1,
});

/** 按目标像素渲染源图并返回 PNG buffer；元素截图即精确尺寸，无额外缩放。 */
async function renderPng(px) {
  const html = [
    '<!doctype html>',
    '<html><head><meta charset="utf-8"><style>',
    'html, body { margin: 0; background: transparent; }',
    `#icon { display: block; width: ${px}px; height: ${px}px; }`,
    '</style></head>',
    `<body><img id="icon" src="${sourceUrl}" alt="" /></body></html>`,
  ].join('\n');
  await page.setContent(html, { waitUntil: 'load' });
  return page.locator('#icon').screenshot({ omitBackground: true, animations: 'disabled' });
}

for (const icon of ICONS) {
  await writeFile(resolve('public', icon.file), await renderPng(icon.px));
}

// ICO 容器：现代浏览器支持每个条目直接放 PNG（ICO 规范允许 PNG 载荷）。
const pngs = [];
for (const size of FAVICON_SIZES) pngs.push({ size, data: await renderPng(size) });
await browser.close();

const header = Buffer.alloc(6);
header.writeUInt16LE(0, 0); // reserved
header.writeUInt16LE(1, 2); // type: icon
header.writeUInt16LE(pngs.length, 4);
const directory = Buffer.alloc(16 * pngs.length);
let offset = 6 + directory.length;
pngs.forEach((entry, index) => {
  const at = index * 16;
  directory[at] = entry.size; // width（<=255，无需用 0 表示 256）
  directory[at + 1] = entry.size; // height
  directory[at + 2] = 0; // 调色板颜色数
  directory[at + 3] = 0; // reserved
  directory.writeUInt16LE(1, at + 4); // planes
  directory.writeUInt16LE(32, at + 6); // bpp
  directory.writeUInt32LE(entry.data.length, at + 8);
  directory.writeUInt32LE(offset, at + 12);
  offset += entry.data.length;
});
await writeFile(
  resolve('public', 'favicon.ico'),
  Buffer.concat([header, directory, ...pngs.map((png) => png.data)]),
);
console.log(`生成完成：${ICONS.map((icon) => `public/${icon.file}`).join('、')}、public/favicon.ico`);
// Rasterize Astral's SVG for browser, PWA and iOS icons with headless Chromium.
import { chromium } from '@playwright/test';
import { readFile, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';

const SOURCE = resolve('public/astral.svg');
const ICONS = [
  { file: 'icon-192.png', px: 192 },
  { file: 'icon-512.png', px: 512 },
  { file: 'apple-touch-icon.png', px: 180 },
];
const FAVICON_SIZES = [16, 32, 48];

const source = await readFile(SOURCE);
const sourceUrl = `data:image/svg+xml;base64,${source.toString('base64')}`;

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
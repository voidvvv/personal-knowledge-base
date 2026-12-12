import { chromium } from '@playwright/test';
import fs from 'node:fs';
let failed = false;
const b = await chromium.launch(),
  dir = process.env.TEMP + '/folio-' + (process.argv[2] ?? 'review');
fs.mkdirSync(dir, { recursive: true });
await Promise.all(
  [320, 390, 768, 1440].map(async (width) => {
    const p = await b.newPage({
      viewport: { width, height: width === 1440 ? 960 : 844 },
      hasTouch: width < 1000,
      isMobile: width < 1000,
    });
    await p.route('**/*', (r) =>
      r.request().url().startsWith('http://127.0.0.1:5179/') ? r.continue() : r.abort(),
    );
    p.on('pageerror', (e) => {
      failed = true;
      console.error(e.message);
    });
    p.setDefaultTimeout(4000);
    async function theme(label, capture = false) {
      if (width < 960) {
        await p.locator('.folio-theme-trigger').click();
        for (const option of ['明亮', '黑暗', '跟随系统']) {
          await p
            .getByRole('menuitem', { name: option, exact: true })
            .waitFor({ state: 'visible' });
        }
        if (capture) await snap('theme');
        await p.getByRole('menuitem', { name: label, exact: true }).click();
      } else {
        await p.locator('.kb-theme-switch').getByText(label, { exact: true }).click();
      }
      const expected = label === '黑暗' ? 'dark' : 'light';
      await p.locator('html[data-theme="' + expected + '"]').waitFor();
      await p.waitForTimeout(230);
    }
    async function snap(name) {
      await p.waitForTimeout(470);
      const dim = await p.evaluate(() => [
        document.documentElement.scrollWidth,
        document.body.innerText.slice(0, 140),
      ]);
      if (dim[0] > width) {
        failed = true;
        console.error('overflow', width, name, dim[0]);
      }
      await p.screenshot({ path: dir + '/' + width + '-' + name + '.png', animations: 'disabled' });
    }
    for (const [name, path] of Object.entries({
      home: '',
      docs: 'documents',
      kb: 'kb',
      memos: 'memos',
      detail: 'memos/b2734191-3c35-41a2-9390-000000000030',
      chat: 'chat',
      mcp: 'mcp',
      login: 'login',
      missing: '404',
      styles: 'dev/styles',
    })) {
      try {
        await p.goto('http://127.0.0.1:5179/' + path, { waitUntil: 'domcontentloaded' });
        await p.locator('main,.kb-login-page').first().waitFor();
        if (!path) await p.locator('.kb-recent-row').first().waitFor();
        await snap(name);
        if (name === 'home') {
          for (const [i, k] of ['upload', 'web'].entries()) {
            await p.locator('.kb-quick-card').nth(i).click();
            await snap(k);
            if (k === 'upload') {
              await p
                .locator('input[type=file]')
                .first()
                .setInputFiles({
                  name: '阅读摘录.txt',
                  mimeType: 'text/plain',
                  buffer: Buffer.from('仅用于验证选择文件'),
                });
              await p.getByText('阅读摘录.txt').first().waitFor();
              await snap('file');
            }
            await p.keyboard.press('Escape');
            await p.waitForTimeout(400);
          }
          await p.locator('.folio-search input').fill('街道');
          await p.keyboard.press('Enter');
          await p.locator('.folio-docs').waitFor();
          await snap('search');
          await p.goBack();
          await p.locator('.kb-quick-card').last().click();
          const input = p.locator('.kb-chat-input textarea').first();
          await input.fill('怎样观察公共空间的使用情况？');
          await input.dispatchEvent('keydown', { key: 'Enter', isComposing: true });
          if (!(await input.inputValue())) throw Error('composition submitted');
          await input.press('Enter');
          await p.getByTestId('citation-panel').waitFor();
          await snap('answer');
          const placeholder = await input.getAttribute('placeholder');
          if (width < 960) {
            if (
              placeholder !== '输入问题' ||
              (await p.locator('.kb-chat-input-hint').evaluate((el) => el.clientHeight > 22))
            )
              throw Error('mobile input wrapping');
          } else if (!placeholder?.includes('Shift+Enter')) throw Error('missing shortcut');
          await theme('黑暗');
          await snap('answer-dark');
          await theme('明亮');
          await input.fill('长文本'.repeat(130));
          await p.setViewportSize({ width, height: 520 });
          await snap('keyboard');
          await p.setViewportSize({ width, height: width === 1440 ? 960 : 844 });
          await p.getByTestId('citation-doc-link').click();
          await p.locator('.ant-drawer-open').first().waitFor();
          await snap('citation');
        }
        if (name === 'memos') {
          const remove = p.locator('.folio-memo-delete').first();
          const bounds = await remove.boundingBox();
          if (!bounds || bounds.width < 44 || bounds.height < 44)
            throw Error('small delete target');
          await remove.click();
          await snap('confirm');
          await p
            .locator('.ant-popconfirm')
            .getByRole('button', { name: /取\s*消/ })
            .click();
          await p.locator('.ant-popconfirm').first().waitFor({ state: 'hidden' });
          await remove.click();
          await p.getByRole('button', { name: '永久删除' }).click();
          await p.getByTestId('memo-undo').click();
          await remove.waitFor();
          await theme('黑暗');
          await snap('memos-dark');
          await theme('明亮');
          await p.getByText('更多选项').first().click();
          await snap('options');
          await p.getByTestId('memo-pick-input').setInputFiles('public/icon-192.png');
          await p.getByTestId('memo-selected-files').waitFor();
          await p.getByTestId('memo-camera-input').setInputFiles('public/apple-touch-icon.png');
          await snap('photos');
        }
        if (name === 'docs') {
          await p
            .getByRole('button', { name: /查\s*看/ })
            .first()
            .click();
          await snap('reader');
        }
        if (name === 'kb') {
          await p
            .getByRole('button', { name: /新建知识库/ })
            .first()
            .click();
          await snap('create');
        }
        if (name === 'detail') {
          await p.getByTestId('memo-edit').click();
          await snap('edit');
        }
        if (name === 'chat' && width < 960) {
          await p.locator('.kb-chat-narrow-trigger').click();
          await snap('scope');
        }
      } catch (e) {
        failed = true;
        console.log(width, name, e.message.slice(0, 150));
      }
    }
    await p.goto('http://127.0.0.1:5179/');
    await p.locator('.kb-recent-row').first().waitFor();
    await theme('黑暗', true);
    await snap('dark');
    if (width < 960) {
      await p.getByLabel('打开导航').click();
      await snap('nav');
    } else {
      await p.getByLabel('折叠侧边栏').click();
      await snap('collapsed');
    }
    await p.goto('http://127.0.0.1:5179/');
    await p.locator('.folio-shelf').first().click();
    await p.locator('.folio-docs .ant-table-row').first().waitFor();
    if ((await p.locator('.folio-docs .ant-table-row').count()) !== 2)
      throw Error('category scope');
    await p.route('**/api/v1/categories?*', (r) =>
      r.fulfill({
        json: {
          success: true,
          code: 'OK',
          message: null,
          details: null,
          data: { items: [], total: 0, page: 1, limit: 100 },
        },
      }),
    );
    await p.goto('http://127.0.0.1:5179/');
    await p.getByText('新建知识库').first().waitFor();
    await snap('empty');
    await p.route('**/api/v1/categories?*', (r) =>
      r.fulfill({
        status: 400,
        json: { success: false, code: 'DEMO', message: '模拟失败', details: null },
      }),
    );
    await p.goto('http://127.0.0.1:5179/');
    await p.locator('.ant-alert-error').waitFor({ timeout: 13000 });
    await snap('error');
    await p.close();
  }),
);
await b.close();
if (failed) process.exitCode = 1;
else console.log('passed', dir);

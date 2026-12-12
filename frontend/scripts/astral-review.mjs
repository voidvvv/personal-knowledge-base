import { chromium } from '@playwright/test';
import fs from 'node:fs';
const dir = process.env.TEMP + '/astral-' + process.argv[2];
fs.mkdirSync(dir, { recursive: true });
const b = await chromium.launch({ args: ['--enable-unsafe-swiftshader'] });
try {
  for (const width of [1440, 390, 320, 768]) {
    const p = await b.newPage({
      viewport: { width, height: width === 1440 ? 960 : 844 },
      colorScheme: width === 768 ? 'light' : 'dark',
      isMobile: width < 960,
      hasTouch: width < 960,
    });
    p.setDefaultTimeout(10000);
    p.on('pageerror', (e) => console.log(e.message));
    await p.addInitScript((disable) => {
      window.draws = 0;
      for (const name of ['drawArrays', 'drawElements']) {
        const fn = WebGL2RenderingContext.prototype[name];
        WebGL2RenderingContext.prototype[name] = function (...args) {
          window.draws++;
          return fn.apply(this, args);
        };
      }
      if (disable) {
        const f = HTMLCanvasElement.prototype.getContext;
        HTMLCanvasElement.prototype.getContext = function (t, ...a) {
          return t === 'webgl2' ? null : f.call(this, t, ...a);
        };
      }
    }, width === 320);
    await p.route('**/*', (r) =>
      r.request().url().startsWith('http://127.0.0.1:5179/') ? r.continue() : r.abort(),
    );
    await p.goto('http://127.0.0.1:5179');
    await p.waitForSelector('.planet');
    await p.waitForTimeout(1200);
    const snap = async (name) => {
      await p.screenshot({ path: dir + '/' + width + name + '.png' });
      console.log(
        width,
        name,
        await p.evaluate(() => [
          document.documentElement.scrollWidth,
          window.draws,
          performance.now().toFixed(),
        ]),
      );
    };
    await snap('home');
    const draws = await p.evaluate(() => window.draws);
    if ((draws === 0) !== (width === 320)) throw Error('Unexpected GL state');
    await p.waitForTimeout(600);
    console.log('Idle draws', (await p.evaluate(() => window.draws)) - draws);
    if (process.argv[2] !== 'one') {
      await p.locator('.mission input').first().fill('街');
      await p.waitForTimeout(900);
      await snap('search');
      await p.keyboard.press('Escape');
      await p.locator('.planet').first().click();
      await p.waitForSelector('.kb-doc-name');
      await p.waitForTimeout(1800);
      await snap('docs');
      for (const path of ['kb', 'memos', 'chat', 'mcp']) {
        await p.goto('http://127.0.0.1:5179/' + path);
        await p.waitForTimeout(1800);
        await snap(path);
      }
    }
    await p.close();
  }
} finally {
  await b.close();
}

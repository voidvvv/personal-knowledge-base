import { chromium } from '@playwright/test';
import { writeFileSync } from 'node:fs';
const browser = await chromium.launch();
const p = await browser.newPage();
const data = await p.evaluate(() => {
  const c = document.createElement('canvas'),
    x = c.getContext('2d');
  c.width = 2400;
  c.height = 1440;
  x.scale(2, 2);
  x.fillStyle = '#080b20';
  x.fillRect(0, 0, 1200, 720);
  x.translate(600, 360);
  let seed = 57;
  const r = () => (seed = (seed * 16807) % 2147483647) / 2147483647;
  function glow(a, b, r, color, h = 1) {
    x.save();
    x.translate(a, b);
    x.scale(1, h);
    let g = x.createRadialGradient(0, 0, 0, 0, 0, r);
    g.addColorStop(0, color);
    g.addColorStop(1, 'transparent');
    x.fillStyle = g;
    x.fillRect(-r, -r, 2 * r, 2 * r);
    x.restore();
  }
  x.globalCompositeOperation = 'lighter';
  x.rotate(-0.29);
  glow(-160, 0, 540, '#103480', 0.68);
  glow(165, 10, 470, '#481889', 0.71);
  for (let i = 0; i < 2900; i++) {
    let a = r() * 1500 - 750,
      b = r() * 1080 - 540,
      s = r() ** 6 * 1.2 + 0.2;
    x.fillStyle = 'rgba(200,230,255,' + r() * 0.8 + ')';
    x.fillRect(a, b, s, s);
    if (s > 1.35) {
      glow(a, b, 7, '#4087ec88');
      glow(a, b, 9, '#a9dbff99', 0.07);
    }
  }
  for (let j = 0; j < 2; j++) {
    for (let i = 0; i < 1050; i++) {
      let t = r(),
        rad = 119 + t ** 2 * 475,
        phase = t * 13,
        alpha = r() ** 3 * (1 - t) * 0.32;
      const point = (a) => [
        rad * Math.cos(a),
        rad * 0.33 * Math.sin(a) + Math.sin(phase + a * 2) * t * 37,
      ];
      x.beginPath();
      for (let k = 0; k <= 200; k++) {
        let a = (k / 200 + j + 1) * Math.PI;
        x.lineTo(...point(a));
      }
      x.strokeStyle = 'rgba(' + (i % 4 ? '63,139,255' : '195,86,255') + ',' + alpha + ')';
      x.lineWidth = 0.2 + r() * 0.65;
      x.stroke();
      for (let k = 0; k < 70; k++) {
        let [a, b] = point((r() + j + 1) * Math.PI),
          s = r() ** 5 * 1.3;
        x.fillStyle = 'rgba(158,204,255,' + r() * 0.65 + ')';
        x.fillRect(a, b + (r() - 0.5) * r() * 110, s, s);
      }
    }
    if (!j) {
      glow(0, 0, 187, '#7ccaff');
      x.globalCompositeOperation = 'source-over';
      let g = x.createRadialGradient(12, 22, 48, 0, 0, 119);
      ['#040622', '#0b0b36', '#17206a', '#3855bf', '#96efff', '#ffffff'].forEach((v, i) =>
        g.addColorStop([0, 0.55, 0.8, 0.944, 0.986, 1][i], v),
      );
      x.fillStyle = g;
      x.beginPath();
      x.arc(0, 0, 119, 0, 7);
      x.fill();
      x.globalCompositeOperation = 'lighter';
      glow(-51, -102, 70, '#61ddff');
      glow(92, 47, 110, '#b127bb');
    }
  }
  glow(-125, 0, 290, '#40ccff', 0.03);
  glow(129, 0, 225, '#ff7dff', 0.035);
  return c.toDataURL('image/webp', 0.94);
});
writeFileSync('public/halo.webp', Buffer.from(data.split(',')[1], 'base64'));
await browser.close();

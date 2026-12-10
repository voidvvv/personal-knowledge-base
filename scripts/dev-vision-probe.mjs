#!/usr/bin/env node
// 智谱视觉模型直调测试（里程碑一③，技术验证用，不是功能代码）。
// 零依赖（Node 18+ 自带 fetch）。密钥从进程环境变量 ZAI_API_KEY 读入，
// 不打印、不写进任何文件、不进提交。
//
// 用法（仓库根目录，样图由 scripts/dev-vision-samples.ps1 生成到 .vision-out/samples）：
//   node scripts/dev-vision-probe.mjs run --model <名> --runs 3
//   node scripts/dev-vision-probe.mjs multi --model <名>
//   node scripts/dev-vision-probe.mjs report
//
// 子命令：
//   run    每张样图 × N 次调用，逐次记耗时与返回，追加写 .vision-out/<model>.jsonl
//   multi  一次请求带 3 张图，验证 17.9.1 的“一次请求多图”依赖项
//   report 汇总 jsonl 对照 manifest 的 ground truth，产出 .vision-out/report-<model>.md
import { readFileSync, appendFileSync, readdirSync, mkdirSync, writeFileSync, existsSync } from 'node:fs';
import { join } from 'node:path';

const BASE = (process.env.ZHIPU_BASE_URL || 'https://open.bigmodel.cn/api/paas/v4').replace(/\/$/, '');

const KEY = process.env.ZAI_API_KEY;
if (!KEY) {
  console.error('缺少环境变量 ZAI_API_KEY。在 shell 里导出后再跑；密钥不落盘、不打印。');
  process.exit(1);
}

const args = process.argv.slice(2);
const cmd = args[0] || '';
const opt = (name, def) => {
  const i = args.indexOf(name);
  return i >= 0 && args[i + 1] ? args[i + 1] : def;
};

const OUT_DIR = opt('--dir', '.vision-out');
const SAMPLES = join(IMG_DIR_PREFIX(), 'samples');
function IMG_DIR_PREFIX() { return OUT_DIR; }
const MANIFEST = join(SAMPLES, 'manifest.json');

// 对齐 17.9.1：要“图里有什么”与“图里的文字”两样。
const PROMPT = '请分两段输出：1. 图里有什么（一到两句话）。2. 图里的文字：照原样逐行抄下来；图里没有文字就只写：无文字。';
const MIME = { '.png': 'image/png', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.gif': 'image/gif', '.webp': 'image/webp' };

function statusLine(s) { console.log(s); }

async function callVision(model, parts, promptText) {
  if (model === 'glm-ocr') return callLayout(parts[0].image_url.url);
  const body = {
    model,
    messages: [{ role: 'user', content: [...parts, { type: 'text', text: promptText }] }],
    temperature: 0.1,
  };
  const t0 = Date.now();
  const res = await fetch(BASE + '/chat/completions', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + KEY },
    body: JSON.stringify(body),
  });
  const ms = Date.now() - t0;
  let payload = null;
  try { payload = await res.json(); } catch { /* 非 JSON 返回按原文记录 */ }
  if (!res.ok) {
    const msg = payload && payload.error ? JSON.stringify(payload.error) : 'HTTP ' + res.status;
    throw new Error('调用失败 ' + msg);
  }
  const c = payload && payload.choices && payload.choices[0] && payload.choices[0].message;
  return { ms, content: c ? String(c.content || '') : JSON.stringify(payload).slice(0, 500) };
}

function listSampleImages() {
  if (!existsSync(SAMPLES)) {
    console.error('样图目录不存在：' + SAMPLES + '。先跑 powershell -ExecutionPolicy Bypass -File scripts/dev-vision-samples.ps1');
    process.exit(1);
  }
  return readdirSync(SAMPLES).filter((f) => /\.(png|jpe?g|gif|webp)$/i.test(f)).sort();
}

function loadManifest() {
  if (!existsSync(MANIFEST)) {
    console.error('缺 manifest.json（样图目录里）。先跑 scripts/dev-vision-samples.ps1。');
    process.exit(1);
  }
  const raw = readFileSync(MANIFEST, 'utf8').replace(/^\uFEFF/, '');
  const parsed = JSON.parse(raw);
  return Array.isArray(parsed) ? parsed : parsed.images || [];
}

// run：每张样图 × N 次调用（第 1 次与后续各记耗时）
async function cmdRun() {
  const model = opt('--model', 'glm-4.6v-flash');
  const runs = Number(opt('--runs', '3'));
  mkdirSync(OUT_DIR, { recursive: true });
  const files = listSampleImages();
  const outPath = join(OUT_DIR, model + '.jsonl');
  statusLine('模型 ' + model + '，样图 ' + files.length + ' 张，每张 ' + runs + ' 次 → ' + outPath);
  for (const file of files) {
    const b64 = readFileSync(join(SAMPLES, file)).toString('base64');
    const mime = MIME[extOf(file)] || 'image/png';
    for (let i = 1; i <= runs; i++) {
      const rec = { model, image: file, run: i, ts: new Date().toISOString() };
      try {
        const r = await callVision(model, [{ type: 'image_url', image_url: { url: b64 } }], PROMPT);
        rec.ms = r.ms; rec.content = r.content; rec.ok = true;
      } catch (e) {
        rec.ok = false; rec.error = String(e.message || e).slice(0, 300);
      }
      appendFileSync(outPath, JSON.stringify(rec) + '\n');
      statusLine('  ' + file + ' #' + i + ' ' + (rec.ok ? 'ok ' + rec.ms + 'ms' : 'FAIL ' + rec.error));
      if (rec.ok === false && /429/.test(rec.error)) await sleep(10000);
      else await sleep(400);
    }
  }
}

// ---- 辅助 ----
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const extOf = (f) => f.slice(f.lastIndexOf('.')).toLowerCase();

// multi：一次请求带 3 张图（17.9.1 的依赖项验证）
async function cmdMulti() {
  const model = opt('--model', 'glm-4.6v-flash');
  mkdirSync(OUT_DIR, { recursive: true });
  const files = listSampleImages().filter((f) => /^card[12]\.png$|^board1\.png$|^chat1\.png$/.test(f)).slice(0, 3);
  if (files.length < 3) { console.error('样图不足 3 张，先跑样图生成脚本'); process.exit(1); }
  const b64 = (f) => readFileSync(join(SAMPLES, f)).toString('base64');
  const parts = files.map((f) => ({ type: 'image_url', image_url: { url: b64(f) } }));
  console.log('multi 测试：' + model + '，一次请求 ' + files.length + ' 张：' + files.join(', '));
  const rec = { model, kind: 'multi', image: files.join('+'), run: 1, ts: new Date().toISOString(), ok: false };
  try {
    const r = await callVision(model, parts, '这是依次排列的三张图。请按顺序输出每张图里有什么、图里的文字，标明第几张。');
    rec.ms = r.ms; rec.content = r.content; rec.ok = true;
    console.log('ok ' + r.ms + 'ms');
  } catch (e) {
    rec.error = String(e.message || e).slice(0, 300);
    console.log('FAIL ' + rec.error);
  }
  appendFileSync(join(OUT_DIR, model + '.jsonl'), JSON.stringify(rec) + '\n');
}

// report：汇总 jsonl 对照 manifest，产出 markdown 对照表
function cmdReport() {
  const norm = (s) => String(s || '').toLowerCase().replace(/\s+/g, '');
  const manifest = loadManifest();
  const modelsArg = opt('--model', '');
  const models = modelsArg ? [modelsArg] : ['glm-4.6v-flash', 'glm-ocr'];
  const lines = ['# 视觉模型样图测试汇总', ''];
  for (const model of models) {
    const path = join(OUT_DIR, model + '.jsonl');
    if (!existsSync(path)) { lines.push('## ' + model + '：无结果文件'); continue; }
    const recs = readFileSync(path, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l));
    const okRecs = recs.filter((r) => r.ok);
    const firsts = okRecs.filter((r) => r.run === 1);
    const laters = okRecs.filter((r) => r.run > 1);
    const avg = (a) => (a.length ? Math.round(a.reduce((s, r) => s + r.ms, 0) / a.length) : null);
    lines.push('## ' + model);
    lines.push('');
    lines.push('- 调用 ' + recs.length + ' 次，成功 ' + okRecs.length + ' 次，失败 ' + (recs.length - okRecs.length) + ' 次');
    lines.push('- 首次调用平均耗时 ' + avg(firsts) + 'ms（' + firsts.length + ' 次），后续平均 ' + avg(laters) + 'ms（' + laters.length + ' 次）');
    lines.push('');
    lines.push('| 样图 | 类型 | 找到/应有 | 未找到（漏） |');
    lines.push('| --- | --- | --- | --- |');
    for (const img of manifest) {
      const runs = okRecs.filter((r) => r.image === img.file);
      const best = runs.map((r) => norm(r.content));
      const found = img.lines.filter((l) => best.some((c) => c.includes(norm(l)))).length;
      const missing = img.lines.filter((l) => !best.some((c) => c.includes(norm(l))));
      lines.push('| ' + img.file + ' | ' + img.kind + ' | ' + found + '/' + img.lines.length + ' | ' + (missing.join('；') || '—') + ' |');
    }
    lines.push('');
  }
  const out = join(OUT_DIR, 'report.md');
  writeFileSync(out, lines.join('\n'), 'utf8');
  console.log(lines.join('\n'));
}

// 主入口
switch (cmd) {
  case 'run': await cmdRun(); break;
  case 'multi': await cmdMulti(); break;
  case 'report': cmdReport(); break;
  default:
    console.error('用法: node scripts/dev-vision-probe.mjs <run|multi|report> [--model 名] [--runs N] [--dir 目录]');
    process.exit(2);
}
async function callLayout(file) {
  const mime = file.startsWith('iVBORw0') ? 'image/png' : 'image/jpeg';
  file = 'data:' + mime + ';base64,' + file;
  const t0 = Date.now();
  const res = await fetch(BASE + '/layout_parsing', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + KEY },
    body: JSON.stringify({ model: 'glm-ocr', file }),
  });
  const ms = Date.now() - t0;
  let payload = null;
  try { payload = await res.json(); } catch { /* keep raw */ }
  if (!res.ok) {
    const msg = payload && payload.error ? JSON.stringify(payload.error) : 'HTTP ' + res.status;
    throw new Error('调用失败 ' + msg);
  }
  return { ms, content: String(payload.md_results || JSON.stringify(payload).slice(0, 400)) };
}

// 本地测试令牌签发（02·16.5，SQL 同 docs/03 13.3；只对本地测试库 kb-dev-v2 用）。
// 用法：node scripts/issue-local-token.mjs --label <标签> [--db knowledge_base_m3]
// 令牌明文只打印一次（交付本人）；库里只存 SHA-256 哈希。仅允许连本机（host 校验）。
import { randomBytes, createHash } from 'node:crypto';
import pg from 'pg';

function argOf(name, fallback) {
  const index = process.argv.indexOf(name);
  return index >= 0 ? process.argv[index + 1] : fallback;
}

const label = argOf('--label');
const db = argOf('--db', 'knowledge_base_m3');
const port = Number(argOf('--port', '5433'));
const user = argOf('--user', 'kb_dev');
const password = process.env.KB_DEV_PASSWORD ?? 'kb-dev-v2-local';
const host = argOf('--host', 'localhost');
if (!label) {
  console.error('用法：node scripts/issue-local-token.mjs --label <标签> [--db knowledge_base_m3]');
  process.exit(2);
}
if (host !== 'localhost' && host !== '127.0.0.1') {
  console.error('拒绝：本脚本只允许连本机测试库（host 必须 localhost）');
  process.exit(2);
}

const token = 'kbmcp_' + randomBytes(32).toString('base64url');
const tokenHash = createHash('sha256').update(token).digest('hex');
const client = new pg.Client({
  host,
  port,
  user,
  password,
  database: db,
});
try {
  await client.connect();
  await client.query(
    'INSERT INTO kb_mcp_token (id, token_hash, label) VALUES (gen_random_uuid(), $1, $2)',
    [tokenHash, label],
  );
  console.log('TOKEN ISSUED (只显示这一次):');
  console.log(token);
} catch (error) {
  console.error('签发失败：' + (error instanceof Error ? error.message : String(error)));
  process.exit(1);
} finally {
  await client.end().catch(() => undefined);
}

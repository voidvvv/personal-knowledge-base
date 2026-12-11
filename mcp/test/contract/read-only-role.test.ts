import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import pg from 'pg';
import { createDbClient, type DbClient } from '../../src/db';
import { searchChunksInCategories } from '../../src/retrieval';
import {
  assertLocalhostGuard,
  createFixtureDatabase,
  dropFixtureDatabase,
  expandToVectorLiteral,
  fixtureDbUrl,
  loadFixture,
  testDbUrl,
} from './fixture-db';

/**
 * docs/05 §2.6 + §3（评审批次）：用真正的最小权限只读角色跑工具级检索。
 *
 * 目的不是复用所有者连接“看起来能查”，而是核对部署脚本的两件事：
 * 1) 只读角色拿到 kb_category/kb_document/kb_chunk/kb_category_embedding/kb_mcp_token/
 *    kb_memo/kb_memo_fact/kb_memo_fact_revision/kb_deleted_memo_fact 的 SELECT 与 kb_mcp_call_log 的 INSERT/SELECT 后，
 *    复用生产检索 SQL（含 JOIN kb_memo、事实查询与 V15 区间快照）能命中备忘；
 * 2) 该角色没有任何 UPDATE 权限——确认“只读”不是口头约定。
 *
 * 夹具库与角色名都按进程号唯一命名，和 kb-contract.test.ts 并行运行互不干扰；
 * 连接串仍走 fixture-db 的 localhost 护栏，绝不连远程库。
 */
const fixture = loadFixture();
const DB_NAME = `mcp_ro_fixture_${process.pid}`;
const ROLE = `mcp_ro_test_${process.pid}`;
const ROLE_PASSWORD = `mcp-ro-${process.pid}-test`;
const MEMO_CATEGORY = '44444444-4444-4444-8444-444444444444';
const MEMO_DOCUMENT = '44444444-4444-4444-8444-444444444401';
const MEMO_IMAGE = '55555555-5555-4555-8555-555555555501';

let admin: pg.Client;
let fixtureAdmin: pg.Client;
let roleClient: DbClient;

function parseVector(spec: import('./fixture-db').SparseVector): number[] {
  return expandToVectorLiteral(spec, fixture.vectorDims).slice(1, -1).split(',').map(Number);
}

beforeAll(async () => {
  assertLocalhostGuard(testDbUrl());
  await createFixtureDatabase(fixture, DB_NAME);
  admin = new pg.Client({ connectionString: testDbUrl() });
  await admin.connect();
  await admin.query(`DROP ROLE IF EXISTS ${ROLE}`);
  await admin.query(`CREATE ROLE ${ROLE} LOGIN PASSWORD '${ROLE_PASSWORD}'`);
  await admin.query(`GRANT CONNECT ON DATABASE ${DB_NAME} TO ${ROLE}`);

  // 授权与 scripts/dev-db-mcp-role.ps1|sh 同一份最小权限清单。
  fixtureAdmin = new pg.Client({ connectionString: fixtureDbUrl(DB_NAME) });
  await fixtureAdmin.connect();
  await fixtureAdmin.query(`GRANT USAGE ON SCHEMA public TO ${ROLE}`);
  await fixtureAdmin.query(
    'GRANT SELECT ON kb_category, kb_document, kb_chunk, kb_category_embedding, kb_mcp_token,'
    + ` kb_memo, kb_memo_fact, kb_memo_fact_revision, kb_deleted_memo_fact TO ${ROLE}`);
  // 125 推荐方案：只数图片张数，只授 document_id 列；不授整表、不暴露 storage_key/识别文字。
  await fixtureAdmin.query(`GRANT SELECT (document_id) ON kb_memo_image TO ${ROLE}`);
  await fixtureAdmin.query(`GRANT INSERT, SELECT ON kb_mcp_call_log TO ${ROLE}`);

  const roleUrl = new URL(fixtureDbUrl(DB_NAME));
  roleUrl.username = ROLE;
  roleUrl.password = ROLE_PASSWORD;
  roleClient = createDbClient(roleUrl.toString());
});

afterAll(async () => {
  if (roleClient) {
    await roleClient.end();
  }
  if (fixtureAdmin) {
    await fixtureAdmin.end();
  }
  await dropFixtureDatabase(DB_NAME);
  if (admin) {
    await admin.query(`DROP ROLE IF EXISTS ${ROLE}`).catch(() => undefined);
    await admin.end();
  }
});

describe('MCP 最小权限只读角色', () => {
  it('授权清单只给 SELECT（+ 日志 INSERT），没有任何 UPDATE', async () => {
    const privilegeResult = await fixtureAdmin.query<{ table_name: string; can_select: boolean; can_update: boolean }>(
      `SELECT t.table_name,
              has_table_privilege('${ROLE}', quote_ident(t.table_name), 'SELECT') AS can_select,
              has_table_privilege('${ROLE}', quote_ident(t.table_name), 'UPDATE') AS can_update
       FROM (VALUES ('kb_category'), ('kb_document'), ('kb_chunk'), ('kb_category_embedding'),
                    ('kb_mcp_token'), ('kb_memo'), ('kb_memo_fact'), ('kb_memo_fact_revision'), ('kb_deleted_memo_fact'))
           AS t(table_name)`,
    );
    const rows = privilegeResult.rows;
    expect(rows).toHaveLength(9);
    for (const row of rows) {
      expect(row.can_select, `${row.table_name} 应有 SELECT`).toBe(true);
      expect(row.can_update, `${row.table_name} 不应有 UPDATE`).toBe(false);
    }
    // kb_memo_image 只授 document_id 列：整表 SELECT/UPDATE 都不给，图片其他列也读不到。
    const imageResult = await fixtureAdmin.query<{
      table_select: boolean; table_update: boolean;
      document_select: boolean; storage_select: boolean; document_update: boolean;
    }>(
      `SELECT has_table_privilege('${ROLE}', 'kb_memo_image', 'SELECT') AS table_select,
              has_table_privilege('${ROLE}', 'kb_memo_image', 'UPDATE') AS table_update,
              has_column_privilege('${ROLE}', 'kb_memo_image', 'document_id', 'SELECT') AS document_select,
              has_column_privilege('${ROLE}', 'kb_memo_image', 'storage_key', 'SELECT') AS storage_select,
              has_column_privilege('${ROLE}', 'kb_memo_image', 'document_id', 'UPDATE') AS document_update`,
    );
    expect(imageResult.rows[0]).toEqual({
      table_select: false, table_update: false,
      document_select: true, storage_select: false, document_update: false,
    });
    const logResult = await fixtureAdmin.query<{ can_insert: boolean; can_update: boolean }>(
      `SELECT has_table_privilege('${ROLE}', 'kb_mcp_call_log', 'INSERT') AS can_insert,
              has_table_privilege('${ROLE}', 'kb_mcp_call_log', 'UPDATE') AS can_update`,
    );
    expect(logResult.rows[0].can_insert).toBe(true);
    expect(logResult.rows[0].can_update).toBe(false);
  });

  it('只读角色跑生产检索 SQL 能命中备忘、读事实表并数图片张数', async () => {
    // 给 M1 插一张图片：只统计张数，role 只有 document_id 列 SELECT 也能数出来。
    await fixtureAdmin.query(
      `INSERT INTO kb_memo_image (id, document_id, seq, storage_key, mime_type, byte_size)
       VALUES ($1, $2, 1, $3, 'image/jpeg', 1024)`,
      [MEMO_IMAGE, MEMO_DOCUMENT, 'contract/test-memo-image.jpg'],
    );
    const question = fixture.questions.find((q) => q.id === 'q7');
    expect(question).toBeDefined();
    const asOf = new Date(fixture.defaultAsOf);
    const chunks = await searchChunksInCategories(roleClient, {
      categoryIds: [MEMO_CATEGORY],
      queryVector: parseVector(question!.vector),
      candidateLimit: 10,
      minSimilarity: 0.5,
      memoMinSimilarity: 0.5,
      memoMax: null,
      asOf,
      asOfDayStart: asOf,
      rangeFrom: null,
      rangeUntil: null,
      topK: 5,
    });
    expect(chunks.length).toBeGreaterThan(0);
    expect(chunks.some((chunk) => chunk.sourceType === 'MEMO')).toBe(true);
    const memoChunk = chunks.find((chunk) => chunk.documentId === MEMO_DOCUMENT);
    expect(memoChunk?.sourceType).toBe('MEMO');
    expect(memoChunk?.memoImageCount).toBe(1);
    // kb_memo_fact / kb_memo_fact_revision 的 SELECT 也在授权内：工具出参读事实与
    // V15 CLOSE 快照时不会 SQL_FAILED。
    const facts = await roleClient.query<{ total: string }>('SELECT count(*)::text AS total FROM kb_memo_fact');
    expect(Number(facts[0].total)).toBe(0);
    const revisions = await roleClient.query<{ total: string }>(
      'SELECT count(*)::text AS total FROM kb_memo_fact_revision');
    expect(Number(revisions[0].total)).toBe(0);
  });

  it('只读角色尝试更新备忘记事会被数据库拒绝', async () => {
    await expect(roleClient.query("UPDATE kb_memo SET content = 'tampered'"))
      .rejects.toMatchObject({ code: '42501' });
  });
});

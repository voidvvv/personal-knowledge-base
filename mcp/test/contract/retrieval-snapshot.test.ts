import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import pg from 'pg';
import { createDbClient, type DbClient } from '../../src/db';
import { searchChunksInCategories } from '../../src/retrieval';
import {
  assertLocalhostGuard,
  createFixtureDatabase,
  dropFixtureDatabase,
  fixtureDbUrl,
  loadFixture,
  testDbUrl,
} from './fixture-db';

/**
 * docs/05 §2.12：MCP 切片与事实读同一快照。
 *
 * 包装 DbClient，在切片 SQL 返回后、事实 SQL 执行前提交一次发布
 * （published_version 0→1）。REPEATABLE READ 下事实查询仍看事务开始时的快照，
 * 旧切片只带 v0 事实；若退回 READ COMMITTED，事实查询会看到 v1 并把新证据
 * 挂到旧切片上。
 */
const fixture = loadFixture();
const DB_NAME = `mcp_read_snapshot_${process.pid}`;
const MEMO_DOC = '44444444-4444-4444-8444-444444444401';
const MEMO_CATEGORY = '44444444-4444-4444-8444-444444444444';
const OLD_FACT = '99999999-9999-4999-8999-999999999901';
const NEW_FACT = '99999999-9999-4999-8999-999999999902';
const INDEPENDENT_FACT = '99999999-9999-4999-8999-999999999903';

const PARAMS = {
  categoryIds: [MEMO_CATEGORY],
  candidateLimit: 10,
  minSimilarity: 0.5,
  memoMinSimilarity: 0.5,
  memoMax: null,
  asOf: new Date('2026-12-10T00:00:00Z'),
  asOfDayStart: new Date('2026-12-10T00:00:00Z'),
  rangeFrom: null,
  rangeUntil: null,
  topK: 5,
};

function vectorForQuestion(): number[] {
  const values = new Array<number>(fixture.vectorDims).fill(0);
  values[5] = 1;
  return values;
}

let client: DbClient;
let admin: pg.Client;

beforeAll(async () => {
  assertLocalhostGuard(testDbUrl());
  await createFixtureDatabase(fixture, DB_NAME);
  admin = new pg.Client({ connectionString: fixtureDbUrl(DB_NAME) });
  await admin.connect();
  await admin.query('UPDATE kb_document SET version = 1, published_version = 0 WHERE id = $1', [MEMO_DOC]);
  await admin.query(
    `INSERT INTO kb_memo_fact (id, document_id, category_id, subject_key, attribute_key, value_type,
        value_text, valid_from, valid_until, recorded_at, source_revision, evidence_start, evidence_end,
        evidence_text, status)
     VALUES ($1, $3, $4, '同快照', '值班电话', 'PHONE', '13800000001', '2026-01-01T00:00:00Z',
        '2026-12-01T00:00:00Z', '2026-01-02T00:00:00Z', 0, 0, 5, '旧证据甲', 'CONFIRMED'),
            ($2, $3, $4, '同快照', '备用电话', 'PHONE', '13800000002', '2026-01-01T00:00:00Z',
        NULL, '2026-01-02T00:00:00Z', 0, 0, 6, '独立旧证据', 'CONFIRMED')`,
    [OLD_FACT, INDEPENDENT_FACT, MEMO_DOC, MEMO_CATEGORY],
  );
  const newFactId = NEW_FACT;
  await admin.query(
    `INSERT INTO kb_memo_fact (id, document_id, category_id, subject_key, attribute_key, value_type,
        value_text, valid_from, recorded_at, source_revision, evidence_start, evidence_end,
        evidence_text, status)
     VALUES ($1, $2, $3, '同快照', '值班电话', 'PHONE', '13900000001', '2026-12-01T00:00:00Z',
        '2026-12-02T00:00:00Z', 1, 0, 5, '新证据乙', 'CANDIDATE')`,
    [newFactId, MEMO_DOC, MEMO_CATEGORY],
  );
  await admin.query(
    `UPDATE kb_memo_fact SET valid_until = '2026-12-01T00:00:00Z', superseded_by = $1 WHERE id = $2`,
    [newFactId, OLD_FACT],
  );
  await admin.query(`UPDATE kb_memo_fact SET status = 'CONFIRMED' WHERE id = $1`, [newFactId]);
  await admin.query(
    `INSERT INTO kb_memo_fact_revision (id, fact_id, document_id, action, previous_valid_from,
        previous_valid_until, previous_status, previous_superseded_by, new_valid_from, new_valid_until,
        new_status, new_superseded_by, recorded_at)
     VALUES ($1, $2, $3, 'CLOSE', '2026-01-01T00:00:00Z', NULL, 'CONFIRMED', NULL,
        '2026-01-01T00:00:00Z', '2026-12-01T00:00:00Z', 'CONFIRMED', $4, '2026-12-02T00:00:00Z')`,
    ['99999999-9999-4999-8999-999999999904', OLD_FACT, MEMO_DOC, NEW_FACT],
  );
  client = createDbClient(fixtureDbUrl(DB_NAME));
});

afterAll(async () => {
  if (client) {
    await client.end();
  }
  if (admin) {
    await admin.end();
  }
  await dropFixtureDatabase(DB_NAME);
});

describe('MCP 检索同快照', () => {
  it('发布卡在切片与事实两条读之间时，仍按同一快照返回旧证据', async () => {
    await admin.query('UPDATE kb_document SET published_version = 0 WHERE id = $1', [MEMO_DOC]);
    let publishedMidRead = false;
    const wrapped: DbClient = {
      async query<T = Record<string, unknown>>(text: string, values?: unknown[]): Promise<T[]> {
        const rows = await client.query<T>(text, values);
        if (!publishedMidRead && text.includes('WITH nearest AS MATERIALIZED')) {
          publishedMidRead = true;
          await admin.query('UPDATE kb_document SET published_version = 1 WHERE id = $1', [MEMO_DOC]);
        }
        return rows;
      },
      end: () => client.end(),
    };
    const chunks = await searchChunksInCategories(wrapped, {
      ...PARAMS,
      queryVector: vectorForQuestion(),
    });
    const hit = chunks.find((chunk) => chunk.documentId === MEMO_DOC)!;
    expect(publishedMidRead).toBe(true);
    expect(hit.facts.map((fact) => fact.factId).sort()).toEqual([OLD_FACT, INDEPENDENT_FACT]);
    expect(hit.facts.some((fact) => fact.factId === NEW_FACT)).toBe(false);
    await admin.query('UPDATE kb_document SET published_version = 0 WHERE id = $1', [MEMO_DOC]);
  });
});

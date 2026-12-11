import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import pg from 'pg';
import { createDbClient, type DbClient } from '../../src/db';
import { findMemoFacts, searchChunksInCategories } from '../../src/retrieval';
import {
  assertLocalhostGuard,
  createFixtureDatabase,
  dropFixtureDatabase,
  fixtureDbUrl,
  loadFixture,
  testDbUrl,
} from './fixture-db';

/**
 * docs/05 §2.11：MCP 与 Web 同一口径——已发布切片的证据按 `published_version` 划界。
 *
 * 夹具 M1 的切片按 v0 发布；v1 正文还没发布时，v1 绑定的事实不能出现在 v0 切片上；
 * v0 中已被 v1 事实关闭的那条仍作为旧版证据保留（标注 sourceRevision=0），独立的
 * v0 事实也保留。`published_version` 切到 1 后，新事实接管、被关闭的 v0 事实退出。
 */
const fixture = loadFixture();
const DB_NAME = `mcp_fact_version_${process.pid}`;
const MEMO_DOC = '44444444-4444-4444-8444-444444444401';
const MEMO_CATEGORY = '44444444-4444-4444-8444-444444444444';
const OLD_FACT = '99999999-9999-4999-8999-999999999901';
const NEW_FACT = '99999999-9999-4999-8999-999999999902';
const INDEPENDENT_FACT = '99999999-9999-4999-8999-999999999903';

function vectorForQuestion(): number[] {
  const dims = fixture.vectorDims;
  const values = new Array<number>(dims).fill(0);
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
     VALUES ($1, $4, $5, '版本边界', '值班电话', 'PHONE', '13800000001', '2026-01-01T00:00:00Z',
        '2026-12-01T00:00:00Z', '2026-01-02T00:00:00Z', 0, 0, 5, '旧证据甲', 'CONFIRMED'),
            ($2, $4, $5, '版本边界', '值班电话', 'PHONE', '13900000001', '2026-12-01T00:00:00Z',
        NULL, '2026-12-02T00:00:00Z', 1, 0, 5, '新证据乙', 'CONFIRMED'),
            ($3, $4, $5, '版本边界', '备用电话', 'PHONE', '13800000002', '2026-01-01T00:00:00Z',
        NULL, '2026-01-02T00:00:00Z', 0, 0, 6, '独立旧证据', 'CONFIRMED')`,
    [OLD_FACT, NEW_FACT, INDEPENDENT_FACT, MEMO_DOC, MEMO_CATEGORY],
  );
  await admin.query('UPDATE kb_memo_fact SET superseded_by = $1 WHERE id = $2', [NEW_FACT, OLD_FACT]);
  // V15 CLOSE 快照：草稿关闭暂不生效时，旧证据恢复到这里的前值（NULL=原本无期限）。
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

async function queryFacts(): Promise<import('../../src/retrieval').MemoFactRow[]> {
  const chunks = await searchChunksInCategories(client, {
    categoryIds: [MEMO_CATEGORY],
    queryVector: vectorForQuestion(),
    candidateLimit: 10,
    minSimilarity: 0.5,
    memoMinSimilarity: 0.5,
    memoMax: null,
    asOf: new Date('2026-12-10T00:00:00Z'),
    asOfDayStart: new Date('2026-12-10T00:00:00Z'),
    rangeFrom: null,
    rangeUntil: null,
    topK: 5,
  });
  const hit = chunks.find((chunk) => chunk.documentId === MEMO_DOC);
  expect(hit).toBeDefined();
  return hit!.facts;
}

describe('MCP 事实证据按已发布版本划界', () => {
  it('v1 草稿事实不挂到 v0 切片；被草稿关闭的 v0 事实仍作为旧证据', async () => {
    const facts = await queryFacts();
    expect(facts.map((fact) => fact.valueText).sort()).toEqual(['13800000001', '13800000002']);
    const old = facts.find((fact) => fact.factId === OLD_FACT)!;
    expect(old.sourceRevision).toBe(0);
    expect(old.evidenceText).toBe('旧证据甲');
    expect(old.validUntil).toBeNull();
    expect(facts.some((fact) => fact.factId === NEW_FACT)).toBe(false);
  });

  it('v1 发布后新事实接管，独立旧事实保留并标注独立来源版本', async () => {
    await admin.query('UPDATE kb_document SET published_version = 1 WHERE id = $1', [MEMO_DOC]);
    const facts = await queryFacts();
    expect(facts.map((fact) => fact.valueText).sort()).toEqual(['13800000002', '13900000001']);
    const newFact = facts.find((fact) => fact.factId === NEW_FACT)!;
    expect(newFact.sourceRevision).toBe(1);
    expect(newFact.evidenceText).toBe('新证据乙');
    const independent = facts.find((fact) => fact.factId === INDEPENDENT_FACT)!;
    expect(independent.sourceRevision).toBe(0);
    expect(facts.some((fact) => fact.factId === OLD_FACT)).toBe(false);
  });

  it.each([true, false])('删除后继保持发布边界，已发布=%s', async (published) => {
    const successor = fixture.memos.find((memo) => memo.documentId !== MEMO_DOC
      && memo.categoryId === MEMO_CATEGORY)!.documentId;
    const params = { documentIds: [MEMO_DOC], asOf: new Date('2026-12-10T00:00:00Z') };
    await client.query('BEGIN');
    try {
      await client.query('UPDATE kb_document SET published_version = $1 WHERE id = $2',
        [published ? 1 : null, successor]);
      await client.query('UPDATE kb_memo_fact SET document_id = $1 WHERE id = $2', [successor, NEW_FACT]);
      await client.query(
        "UPDATE kb_memo_fact_revision SET previous_valid_until = '2026-12-31T00:00:00Z' WHERE fact_id = $1",
        [OLD_FACT],
      );
      const before = await findMemoFacts(client, params);
      expect(before.find((fact) => fact.factId === OLD_FACT)?.validUntil)
        .toBe(published ? undefined : '2026-12-31T00:00:00.000Z');
      await client.query('SELECT delete_memo_document($1)', [successor]);
      expect(await findMemoFacts(client, params)).toEqual(before);
    } finally {
      await client.query('ROLLBACK');
    }
  });
});

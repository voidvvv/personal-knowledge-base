import { afterAll, expect, it } from 'vitest';
import pg from 'pg';
import {
  applyMigrations, assertLocalhostGuard, createFixtureDatabase, dropFixtureDatabase,
  fixtureDbUrl, loadFixture, testDbUrl,
} from './fixture-db';

const fixture = loadFixture();
const dbName = 'mcp_memo_upgrade_' + process.pid;
const memo = fixture.memos.find((item) => item.supersededBy !== null)!;
const deletedId = memo.supersededBy!;
const session = '98765432-1000-4000-8000-000000000001';
const message = '98765432-1000-4000-8000-000000000002';
const fact = '98765432-1000-4000-8000-000000000003';
const event = '98765432-1000-4000-8000-000000000004';
let client: pg.Client | undefined;

afterAll(async () => {
  if (client) {
    await client.end();
  }
  assertLocalhostGuard(testDbUrl());
  await dropFixtureDatabase(dbName);
});

it('upgrades a populated V16 database, deletes archived payloads and preserves history', async () => {
  assertLocalhostGuard(testDbUrl());
  await createFixtureDatabase(fixture, dbName, 16);
  client = new pg.Client({ connectionString: fixtureDbUrl(dbName) });
  await client.connect();
  await client.query('UPDATE kb_memo SET archived_at = now() WHERE document_id = $1', [deletedId]);
  await client.query(
    'INSERT INTO chat_session (id, title) VALUES ($1, $2)',
    [session, '旧会话'],
  );
  await client.query(
    "INSERT INTO chat_message (id, session_id, role, content, status) VALUES ($1, $2, 'ASSISTANT', $3, 'COMPLETE')",
    [message, session, '保留旧回答'],
  );
  await client.query(
    `INSERT INTO chat_citation (message_id, rank, chunk_id, document_id, document_title, chunk_index, content,
        similarity) VALUES ($1, 1, $2, $2, '派生标题', 0, '旧引用正文', 1)`,
    [message, deletedId],
  );
  await client.query(
    'INSERT INTO kb_document_text (document_id, content) VALUES ($1, $2)', [deletedId, '旧解析正文'],
  );
  await client.query(
    `INSERT INTO kb_memo_revision (id, document_id, version, content, change_type)
      VALUES ($1, $2, 0, '旧修订正文', 'CORRECTION')`,
    [deletedId, deletedId],
  );
  await client.query(
    `INSERT INTO kb_memo_fact (id, document_id, category_id, subject_key, attribute_key, value_type,
        value_text, evidence_text, valid_from, status)
      VALUES ($1, $2, $3, '对象', '属性', 'TEXT', '旧值', '旧证据', now(), 'CONFIRMED')`,
    [fact, deletedId, memo.categoryId],
  );
  await client.query(
    `INSERT INTO kb_memo_fact_revision (id, fact_id, document_id, action, previous_valid_from,
        previous_status, new_valid_from, new_status)
      VALUES ($1, $2, $3, 'CONFIRM', now(), 'CANDIDATE', now(), 'CONFIRMED')`,
    [event, fact, deletedId],
  );

  await applyMigrations(client, 16, 17);

  for (const table of ['kb_memo', 'kb_chunk', 'kb_document_text', 'kb_memo_fact']) {
    expect((await client.query('SELECT 1 FROM ' + table + ' WHERE document_id = $1', [deletedId])).rowCount).toBe(0);
  }
  expect((await client.query("SELECT to_regclass('kb_memo_revision') AS table_name")).rows[0].table_name).toBeNull();
  expect((await client.query('SELECT 1 FROM kb_document WHERE id = $1', [deletedId])).rowCount).toBe(0);
  expect((await client.query('SELECT superseded_by FROM kb_memo WHERE document_id = $1',
    [memo.documentId])).rows[0].superseded_by).toBe(deletedId);
  expect((await client.query('SELECT fact_id, status FROM kb_deleted_memo_fact WHERE document_id = $1',
    [deletedId])).rows).toEqual([{ fact_id: fact, status: 'CONFIRMED' }]);
  expect((await client.query('SELECT fact_id FROM kb_memo_fact_revision WHERE id = $1',
    [event])).rows[0].fact_id).toBe(fact);
  expect((await client.query(
    `SELECT c.content, c.document_title, m.content AS answer
      FROM chat_citation c JOIN chat_message m ON m.id = c.message_id WHERE c.message_id = $1`, [message],
  )).rows).toEqual([{ content: '', document_title: '已删除的备忘', answer: '保留旧回答' }]);
});

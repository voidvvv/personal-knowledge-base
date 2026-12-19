import { WebStandardStreamableHTTPServerTransport } from '@modelcontextprotocol/server';
import { expect, it, vi } from 'vitest';
import pg from 'pg';
import type { McpServer } from '@modelcontextprotocol/server';
import worker from '../../src/index';
import { hashToken } from '../../src/token';
import { applyMigrations, createFixtureDatabase, dropFixtureDatabase, fixtureDbUrl, loadFixture } from './fixture-db';

const name = 'mcp_revision_protocol_' + process.pid;
const fixture = loadFixture();
const url = fixtureDbUrl(name);

// Node lacks cloudflare:workers. Only replace the runtime bridge and remote embedding service.
vi.mock('agents/mcp', () => ({
  createMcpHandler: (factory: () => McpServer) => async (request: Request) => {
    const server = factory();
    const transport = new WebStandardStreamableHTTPServerTransport({ sessionIdGenerator: undefined, enableJsonResponse: true });
    try {
      await server.connect(transport);
      return await transport.handleRequest(request);
    } finally {
      await server.close();
    }
  },
}));
vi.mock('../../src/zhipu', () => ({
  createEmbedClient: () => ({ embed: async () => [1, ...Array<number>(1023).fill(0)] }),
}));

const token = crypto.randomUUID();
async function rpc(method: string, params: Record<string, unknown>, notification = false, revoked = false) {
  const pending: Promise<unknown>[] = [];
  const request = new Request('http://localhost/mcp', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json', Accept: 'application/json, text/event-stream',
      Authorization: 'Bearer ' + token, Origin: 'http://localhost:5179',
    },
    body: JSON.stringify({ jsonrpc: '2.0', id: notification ? undefined : 1, method, params }),
  });
  const response = await worker.fetch(request, {
    HYPERDRIVE: { connectionString: url }, ZAI_API_KEY: '', MCP_ALLOWED_ORIGINS: 'http://localhost:5179',
    MCP_WIKI_ENABLED: 'true', KB_MATCH_TOP_N: '3', KB_MATCH_MIN_SIMILARITY: '0.5', RAG_TOP_K: '5',
    RAG_MIN_SIMILARITY: '0.5', RAG_MEMO_MIN_SIMILARITY: '0.5', RAG_MEMO_MAX_IN_CONTEXT: '0',
    RAG_CANDIDATE_LIMIT: '10', MCP_RATE_LIMIT_PER_MIN: '60', MEMO_CATEGORY_ID: fixture.categories[3]!.id,
    EMBEDDING_MODEL: 'contract-fixture', EMBEDDING_DIMENSIONS: '1024',
  }, { waitUntil: (promise: Promise<unknown>) => pending.push(promise) } as unknown as ExecutionContext);
  await Promise.all(pending);
  expect(response.status).toBe(revoked ? 401 : notification ? 202 : 200);
  if (notification || revoked) return '';
  const body = await response.json() as { id: number; result: unknown; error?: unknown };
  expect(body.id).toBe(1);
  expect(body.error).toBeUndefined();
  return JSON.stringify(body.result);
}

it('upgrades a populated V21 database before MCP initialization, discovery and tool calls', async () => {
  await createFixtureDatabase(fixture, name, 21);
  const db = new pg.Client({ connectionString: url });
  try {
    await db.connect();
    await db.query("INSERT INTO kb_mcp_token(id,token_hash,label) VALUES (gen_random_uuid(), $1, 'fixture')", [await hashToken(token)]);
    await applyMigrations(db, 21, 24);
    await db.query(`INSERT INTO kb_file_attempt
      (document_id, request_id, category_id, baseline, generation, file_name, content_sha256, storage_key, state)
      SELECT id, gen_random_uuid(), category_id, 1, 0, 'old.txt', repeat('b', 64), 'old.txt', 'BUILDING'
      FROM kb_document WHERE source_type='UPLOAD' LIMIT 1`);
    await applyMigrations(db, 24, 25);
    const legacy = await db.query('SELECT state, payload_ready, claims FROM kb_file_attempt');
    expect(legacy.rows).toEqual([{ state: 'BUILDING', payload_ready: false, claims: 1 }]);
    const check = await db.query("SELECT count(*) AS n FROM kb_document WHERE source_type='UPLOAD' AND current_revision IS NULL");
    expect(Number(check.rows[0].n)).toBe(0);
    expect(await rpc('initialize', {
      protocolVersion: '2025-11-25', capabilities: {}, clientInfo: { name: 'fixture', version: '1' },
    })).toContain('protocolVersion');
    await rpc('notifications/initialized', {}, true);
    const discovery = await rpc('tools/list', {});
    for (const tool of ['search_knowledge_base', 'search_knowledge_base_in', 'list_knowledge_bases', 'get_wiki_index', 'ask_wiki']) {
      expect(discovery).toContain(tool);
    }
    const category = fixture.categories[0]!;
    expect(await rpc('tools/call', { name: 'list_knowledge_bases', arguments: {} })).toContain(category.name);
    const query = { name: 'search_knowledge_base_in', arguments: { question: '并发', knowledgeBaseIds: [category.id] } };
    const doc = fixture.documents.find(item => item.categoryId === category.id && item.sourceType !== 'MEMO')!;
    expect(await rpc('tools/call', query)).toContain(doc.id);
    const oldText = fixture.chunks.find(chunk => chunk.documentId === doc.id)!.content;
    await db.query('BEGIN');
    await db.query(`INSERT INTO kb_file_chunk_archive(id, document_id, revision, ingest_revision, chunk_index, heading_path, content)
      SELECT id, document_id, 1, ingest_revision, chunk_index, heading_path, content FROM kb_chunk WHERE document_id=$1`, [doc.id]);
    await db.query(`INSERT INTO kb_file_revision(document_id, revision, parent, ingest_revision, initial_status)
      VALUES ($1, 2, 1, 1, 'READY')`, [doc.id]);
    await db.query(`UPDATE kb_chunk SET id=gen_random_uuid(), content=$1, ingest_revision=1 WHERE document_id=$2`,
      ['REPLACEMENT-927', doc.id]);
    await db.query('UPDATE kb_document SET current_revision=2, ingest_revision=1, published_ingest_revision=1 WHERE id=$1', [doc.id]);
    await db.query('COMMIT');
    const switched = await rpc('tools/call', query);
    expect(switched).toContain('REPLACEMENT-927');
    expect(switched).not.toContain(oldText);
    const other = fixture.documents.find(item => item.categoryId === category.id && item.id !== doc.id && item.sourceType !== 'MEMO')!;
    await db.query('UPDATE kb_document SET alias_of=$1 WHERE id=$2', [other.id, doc.id]);
    expect(await rpc('tools/call', query)).not.toContain('REPLACEMENT-927');
    expect(await rpc('tools/call', { name: 'get_wiki_index', arguments: { categoryId: category.id } })).toContain('pages');
    await db.query("UPDATE kb_mcp_token SET revoked_at=now() WHERE label='fixture'");
    await rpc('tools/list', {}, false, true);
  } finally {
    await db.end();
    await dropFixtureDatabase(name);
  }
});

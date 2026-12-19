import { WebStandardStreamableHTTPServerTransport } from '@modelcontextprotocol/server';
import { expect, it } from 'vitest';
import pg from 'pg';
import { createKbMcpServer } from '../../src/mcp-server';
import { createDbClient } from '../../src/db';
import { applyMigrations, createFixtureDatabase, dropFixtureDatabase, fixtureDbUrl, loadFixture } from './fixture-db';

const name = 'mcp_revision_protocol_' + process.pid;
const fixture = loadFixture();
const url = fixtureDbUrl(name);

async function rpc(method: string, params: Record<string, unknown>, notification = false) {
  const client = createDbClient(url);
  const pending: Promise<unknown>[] = [];
  const server = createKbMcpServer({
    client, clientEnd: async () => undefined, tokenLabel: 'fixture', connectionString: url,
    waitUntil: promise => pending.push(promise),
    embed: { embed: async () => [1, ...Array<number>(1023).fill(0)] },
    config: {
      wikiEnabled: true, matchTopN: 3, matchMinSimilarity: 0.5, ragTopK: 5, ragMinSimilarity: 0.5,
      ragMemoMinSimilarity: 0.5, ragMemoMaxInContext: 0, ragCandidateLimit: 10, rateLimitPerMin: 60,
      memoCategoryId: fixture.categories[3]!.id, memoTimezone: 'Asia/Shanghai',
      embeddingModel: 'contract-fixture', embeddingDimensions: 1024,
    },
  });
  const transport = new WebStandardStreamableHTTPServerTransport({ sessionIdGenerator: undefined, enableJsonResponse: true });
  try {
    await server.connect(transport);
    const response = await transport.handleRequest(new Request('http://localhost/mcp', {
      method: 'POST', headers: { 'Content-Type': 'application/json', Accept: 'application/json, text/event-stream' },
      body: JSON.stringify({ jsonrpc: '2.0', id: notification ? undefined : 1, method, params }),
    }));
    expect(response.status).toBe(notification ? 202 : 200);
    if (notification) return '';
    const body = await response.json() as { id: number; result: unknown; error?: unknown };
    expect(body.id).toBe(1);
    expect(body.error).toBeUndefined();
    return JSON.stringify(body.result);
  } finally {
    await Promise.all(pending);
    await server.close();
    await client.end();
  }
}

it('upgrades a populated V21 database before MCP initialization, discovery and tool calls', async () => {
  await createFixtureDatabase(fixture, name, 21);
  const db = new pg.Client({ connectionString: url });
  try {
    await db.connect();
    await applyMigrations(db, 21, 25);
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
    await db.query('UPDATE kb_chunk SET content=$1 WHERE document_id=$2', ['REPLACEMENT-927', doc.id]);
    expect(await rpc('tools/call', query)).toContain('REPLACEMENT-927');
  } finally {
    await db.end();
    await dropFixtureDatabase(name);
  }
});

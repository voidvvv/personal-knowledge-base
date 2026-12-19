import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { ToolError } from '../../src/errors';
import { listAll, searchAutoMatch, searchInCategories, withMemoCategory } from '../../src/mcp-server';
import type { DbClient } from '../../src/db';
import type { McpConfig } from '../../src/env';

/**
 * MCP 工具层集成测试（02·18.8 的工具层题目）：不连数据库、不启 workerd，
 * 用 fake DbClient/EmbedClient 在进程内走一遍工具装配。
 *
 * 这里走的是 MCP 的“明确参数”入口（includeMemos/asOf/limit 由调用方直接给参数），
 * 和 Java 主应用把中文自然语言解析成时间条件（TimeParseService）是两条路径；
 * 本文件不复制自然语言解析，只核对工具层对明确参数的处理（逐场景见测试报告）。
 */

const MEMO_KB = '9c4e2a7b-1f3d-4b5a-8c6e-2d7f9a1b3c5e';
const DOC_KB = '11111111-1111-4111-8111-111111111111';
const OTHER_KB = '22222222-2222-4222-8222-222222222222';

interface QueryCall {
  text: string;
  values: unknown[];
}

class FakeDb implements DbClient {
  readonly calls: QueryCall[] = [];
  matchRows: { id: string; name: string; similarity: number }[] = [];
  chunkRows: Record<string, unknown>[] = [];
  listRows: Record<string, unknown>[] = [];
  existingCategories = new Set<string>([MEMO_KB, DOC_KB, OTHER_KB]);

  async query<T = Record<string, unknown>>(text: string, values?: unknown[]): Promise<T[]> {
    this.calls.push({ text, values: values ?? [] });
    if (text.startsWith('BEGIN') || text.startsWith('SET LOCAL') || text.startsWith('COMMIT')
      || text.startsWith('ROLLBACK')) {
      return [];
    }
    if (text.includes('FROM kb_category_embedding')) {
      return this.matchRows as unknown as T[];
    }
    if (text.includes('SELECT id FROM kb_category')) {
      const requested = (values?.[0] as string[] | undefined) ?? [];
      return requested.filter((id) => this.existingCategories.has(id)).map((id) => ({ id })) as unknown as T[];
    }
    if (text.includes('WITH base AS')) {
      return [] as T[];
    }
    if (text.includes('WITH nearest AS MATERIALIZED')) {
      const candidateLimit = Number(values?.[2] ?? 0);
      return this.chunkRows.slice(0, candidateLimit) as unknown as T[];
    }
    if (text.includes('AS document_count')) {
      return this.listRows as unknown as T[];
    }
    throw new Error('未预期的 SQL: ' + text);
  }

  async end(): Promise<void> { /* fake：无连接可关 */ }

  chunkCalls(): QueryCall[] {
    return this.calls.filter((call) => call.text.includes('WITH nearest AS MATERIALIZED')
      && call.text.includes('FROM kb_chunk'));
  }

  existCalls(): QueryCall[] {
    return this.calls.filter((call) => call.text.includes('SELECT id FROM kb_category'));
  }
}

function config(overrides: Partial<McpConfig> = {}): McpConfig {
  return {
    matchTopN: 3,
    matchMinSimilarity: 0.5,
    ragTopK: 5,
    ragMinSimilarity: 0.5,
    ragMemoMinSimilarity: 0.5,
    ragMemoMaxInContext: 0,
    ragCandidateLimit: 10,
    rateLimitPerMin: 60,
    memoCategoryId: MEMO_KB,
    memoTimezone: 'Asia/Shanghai',
    embeddingModel: 'contract-fixture',
    embeddingDimensions: 1024,
    ...overrides,
  };
}

function contextWith(db: FakeDb, overrides: Partial<McpConfig> = {}) {
  return {
    client: db,
    clientEnd: async () => undefined,
    embed: { embed: async () => [1, 0, 0] },
    config: config(overrides),
    tokenLabel: 'tool-integration',
    connectionString: '',
    waitUntil: () => undefined,
  };
}

let nextId = 0;
function chunkRow(sourceType: 'MEMO' | 'UPLOAD', content?: string,
    extra: Record<string, unknown> = {}): Record<string, unknown> {
  nextId += 1;
  const memo = sourceType === 'MEMO';
  return {
    id: '00000000-0000-4000-8000-' + String(nextId).padStart(12, '0'),
    document_id: '10000000-0000-4000-8000-' + String(nextId).padStart(12, '0'),
    category_id: memo ? MEMO_KB : DOC_KB,
    heading_path: memo ? '' : '标题',
    content: content ?? (memo ? '备忘内容 ' + nextId : '文档内容 ' + nextId),
    document_title: '文档 ' + nextId,
    category_name: memo ? '备忘' : '文档库',
    source_type: sourceType,
    recorded_at: new Date('2026-12-01T00:00:00Z'),
    similarity: 0.9,
    document_version: 0,
    memo_valid_from: null,
    memo_valid_until: null,
    memo_occurred_at: null,
    memo_updated_at: memo ? new Date('2026-12-02T00:00:00Z') : null,
    memo_superseded_by: null,
    memo_superseded_at: null,
    memo_image_count: 0,
    has_documents: !memo,
    ...extra,
  };
}

/** 从 chunk 查询的 $2 取实际检索的库集合。 */
function searchedCategoryIds(db: FakeDb): string[] {
  const call = db.chunkCalls().at(-1);
  expect(call).toBeDefined();
  return call!.values[1] as string[];
}

describe('includeMemos（02·18.4，默认 true，关掉时行为不变）', () => {
  it('默认不传：并入预置备忘库，matchedKnowledgeBases 不把备忘库当描述匹配项', async () => {
    const db = new FakeDb();
    // 描述匹配同时命中文档库和备忘库：备忘库只并入、不编造相似度。
    db.matchRows = [
      { id: DOC_KB, name: '文档库', similarity: 0.9 },
      { id: MEMO_KB, name: '备忘', similarity: 0.8 },
    ];
    db.chunkRows = [chunkRow('MEMO')];
    const payload = await searchAutoMatch(contextWith(db), { question: '供应商联系人' });
    expect(payload.matchedKnowledgeBases?.map((item) => item.id)).toEqual([DOC_KB]);
    expect(searchedCategoryIds(db)).toEqual([DOC_KB, MEMO_KB]);
    expect(payload.includedMemos).toBe(true);
    expect(payload.chunks).toHaveLength(1);
    expect(payload.chunks[0].sourceType).toBe('MEMO');
  });

  it('includeMemos=false：不并入、不查备忘库存在性，走原路径', async () => {
    const db = new FakeDb();
    db.matchRows = [{ id: DOC_KB, name: '文档库', similarity: 0.9 }];
    db.chunkRows = [chunkRow('UPLOAD')];
    const payload = await searchAutoMatch(contextWith(db), { question: '线程池', includeMemos: false });
    expect(payload.matchedKnowledgeBases?.map((item) => item.id)).toEqual([DOC_KB]);
    expect(searchedCategoryIds(db)).toEqual([DOC_KB]);
    expect(payload.includedMemos).toBe(false);
    expect(db.existCalls()).toHaveLength(0);
  });

  it('自动匹配未命中文档库但备忘库存在：仍能查备忘（不再提前 NO_MATCH）', async () => {
    const db = new FakeDb();
    db.matchRows = [];
    db.chunkRows = [chunkRow('MEMO', '李工 13900001234')];
    const payload = await searchAutoMatch(contextWith(db), { question: '记过的供应商' });
    expect(payload.matchedKnowledgeBases).toEqual([]);
    expect(payload.message).toBeNull();
    expect(searchedCategoryIds(db)).toEqual([MEMO_KB]);
    expect(payload.includedMemos).toBe(true);
    expect(payload.chunks).toHaveLength(1);
  });

  it('并入备忘库但没有备忘命中时仍返回未匹配说明', async () => {
    const db = new FakeDb();
    db.matchRows = [];
    db.chunkRows = [];
    const result = await searchAutoMatch(contextWith(db), { question: '无相关内容' });
    expect(searchedCategoryIds(db)).toEqual([MEMO_KB]);
    expect(result.includedMemos).toBe(true);
    expect(result.matchedKnowledgeBases).toEqual([]);
    expect(result.chunks).toEqual([]);
    expect(result.message).toContain('未匹配到知识库');
  });

  it('自动匹配未命中且备忘库不存在：静默不并入，返回原来的未匹配说明', async () => {
    const db = new FakeDb();
    db.existingCategories = new Set([DOC_KB]);
    db.matchRows = [];
    const payload = await searchAutoMatch(contextWith(db), { question: '不存在的问题' });
    expect(payload.chunks).toEqual([]);
    expect(payload.includedMemos).toBe(false);
    expect(payload.message).toContain('未匹配到知识库');
    expect(db.chunkCalls()).toHaveLength(0);
  });

  it('指定知识库检索：默认并入；调用方显式给备忘库时不重复加', async () => {
    const db = new FakeDb();
    db.chunkRows = [chunkRow('MEMO')];
    const merged = await searchInCategories(contextWith(db), { question: 'q', knowledgeBaseIds: [DOC_KB] });
    expect(searchedCategoryIds(db)).toEqual([DOC_KB, MEMO_KB]);
    expect(merged.includedMemos).toBe(true);

    const db2 = new FakeDb();
    db2.chunkRows = [chunkRow('MEMO')];
    const explicit = await searchInCategories(contextWith(db2),
      { question: 'q', knowledgeBaseIds: [DOC_KB, MEMO_KB] });
    expect(searchedCategoryIds(db2)).toEqual([DOC_KB, MEMO_KB]);
    expect(explicit.includedMemos).toBe(true);
    // 显式给出的 id 已校验过存在性，不再额外查一次备忘库。
    expect(db2.existCalls()).toHaveLength(1);
  });

  it('withMemoCategory：去重、includeMemos=false 或备忘库不存在都不并入', () => {
    expect(withMemoCategory([DOC_KB], MEMO_KB, true, true)).toEqual([DOC_KB, MEMO_KB]);
    expect(withMemoCategory([DOC_KB, MEMO_KB], MEMO_KB, true, true)).toEqual([DOC_KB, MEMO_KB]);
    expect(withMemoCategory([DOC_KB], MEMO_KB, false, true)).toEqual([DOC_KB]);
    expect(withMemoCategory([DOC_KB], MEMO_KB, true, false)).toEqual([DOC_KB]);
  });
});

describe('备忘元数据（125 采用切片级 + 整条元数据）', () => {
  it('MEMO 切片补状态/后继/图片数/时间，普通文档不出现新增备忘字段（固定 asOf）', async () => {
    const db = new FakeDb();
    const activeId = '10000000-0000-4000-8000-000000000101';
    const successorId = '10000000-0000-4000-8000-000000000102';
    const supersededId = '10000000-0000-4000-8000-000000000103';
    const documentId = '10000000-0000-4000-8000-000000000104';
    const active = chunkRow('MEMO', '当前联系人', {
      document_id: activeId,
      recorded_at: new Date('2026-01-01T00:00:00Z'),
      memo_updated_at: new Date('2026-01-02T00:00:00Z'),
      memo_occurred_at: new Date('2025-12-31T00:00:00Z'),
      memo_image_count: 2,
    });
    const superseded = chunkRow('MEMO', '旧联系人', {
      document_id: supersededId,
      memo_superseded_by: successorId,
      memo_superseded_at: new Date('2026-11-01T00:00:00Z'),
      memo_image_count: 0,
    });
    const futureSupersededId = '10000000-0000-4000-8000-000000000106';
    const futureSuperseded = chunkRow('MEMO', '取代发生在查询之后', {
      document_id: futureSupersededId,
      memo_superseded_by: successorId,
      memo_superseded_at: new Date('2026-12-11T00:00:00Z'),
      memo_image_count: 0,
    });
    const expiredId = '10000000-0000-4000-8000-000000000105';
    const expired = chunkRow('MEMO', '已过期备忘', {
      document_id: expiredId,
      memo_valid_until: new Date('2026-01-01T00:00:00Z'),
      memo_image_count: 1,
    });
    const documentChunk = chunkRow('UPLOAD', '普通文档片段', {
      document_id: documentId,
    });
    db.chunkRows = [active, superseded, futureSuperseded, expired, documentChunk];
    const payload = await searchInCategories(contextWith(db), {
      question: '联系人是谁',
      knowledgeBaseIds: [DOC_KB, MEMO_KB],
      includeMemos: false,
      asOf: '2026-12-10',
    });
    // 显式给出备忘库：不重复加；includeMemos=false 只影响自动并入，不影响显式 id。
    expect(searchedCategoryIds(db)).toEqual([DOC_KB, MEMO_KB]);
    expect(payload.includedMemos).toBe(false);

    const activeChunk = payload.chunks.find((chunk) => chunk.documentId === activeId);
    expect(activeChunk).toMatchObject({
      sourceType: 'MEMO',
      recordedAt: '2026-01-01T00:00:00.000Z',
      occurredAt: '2025-12-31T00:00:00.000Z',
      updatedAt: '2026-01-02T00:00:00.000Z',
      validFrom: null,
      validUntil: null,
      status: 'VALID',
      supersededBy: null,
      imageCount: 2,
    });
    const supersededChunk = payload.chunks.find((chunk) => chunk.documentId === supersededId);
    expect(supersededChunk?.status).toBe('SUPERSEDED');
    expect(supersededChunk?.supersededBy).toBe(successorId);
    const futureChunk = payload.chunks.find((chunk) => chunk.documentId === futureSupersededId);
    // 取代生效时点在 asOfDayStart 之后：查询时仍未取代，不能标 SUPERSEDED。
    expect(futureChunk?.status).toBe('VALID');
    expect(futureChunk?.supersededBy).toBe(successorId);
    const expiredChunk = payload.chunks.find((chunk) => chunk.documentId === expiredId);
    expect(expiredChunk).toMatchObject({ status: 'EXPIRED', imageCount: 1 });

    const normal = payload.chunks.find((chunk) => chunk.documentId === documentId);
    expect(normal?.sourceType).toBe('UPLOAD');
    // 普通文档保持原切片形状：不出现任何新增备忘字段（不是 null 占位）。
    for (const key of ['updatedAt', 'validFrom', 'validUntil', 'status', 'supersededBy', 'imageCount']) {
      expect(Object.prototype.hasOwnProperty.call(normal, key), key).toBe(false);
    }
  });

  it('含备忘开关与时间上限：默认并入备忘库、limit 50 候选放大、状态按固定 asOf 而非墙钟', async () => {
    const autoDb = new FakeDb();
    autoDb.matchRows = [{ id: DOC_KB, name: '文档库', similarity: 0.9 }];
    autoDb.chunkRows = [chunkRow('MEMO')];
    const auto = await searchAutoMatch(contextWith(autoDb), { question: 'q' });
    expect(searchedCategoryIds(autoDb)).toEqual([DOC_KB, MEMO_KB]);
    expect(auto.includedMemos).toBe(true);

    // asOf=2020-01-01（北京时间）：index 0 的 valid_until 是当天 23:59:59（北京），
    // 按 asOfDayStart 仍是当天有效，不能误标 EXPIRED；index 1 的 valid_from=2021 应 NOT_STARTED。
    // 若状态混用墙钟（2026）或用 asOf 而非 asOfDayStart 判终止型，会分别变成 EXPIRED/VALID。
    const db = new FakeDb();
    for (let index = 0; index < 60; index++) {
      db.chunkRows.push(chunkRow('MEMO', '固定 asOf 备忘 ' + index, {
        document_id: '10000000-0000-4000-8000-' + String(index).padStart(12, '0'),
        memo_valid_until: index === 0 ? new Date('2020-01-01T15:59:59Z') : null,
        memo_valid_from: index === 1 ? new Date('2021-01-01T00:00:00Z') : null,
        memo_image_count: index,
      }));
    }
    const payload = await searchInCategories(contextWith(db), {
      question: 'q',
      knowledgeBaseIds: [MEMO_KB],
      includeMemos: false,
      asOf: '2020-01-01',
      limit: 50,
    });
    expect(payload.chunks).toHaveLength(50);
    expect(db.chunkCalls().at(-1)!.values[2]).toBe(50);
    expect(payload.chunks[0]).toMatchObject({
      status: 'VALID', imageCount: 0, validUntil: '2020-01-01T15:59:59.000Z',
    });
    expect(payload.chunks[1]).toMatchObject({ status: 'NOT_STARTED', imageCount: 1 });
  });
});

describe('limit 与候选（docs/06 §2.9：带时间最多 50）', () => {
  it('带时间 limit=50：候选同步放大到 50，工具出参最多 50 条', async () => {
    const db = new FakeDb();
    for (let index = 0; index < 60; index++) {
      db.chunkRows.push(chunkRow('UPLOAD'));
    }
    const payload = await searchInCategories(contextWith(db), {
      question: 'q', knowledgeBaseIds: [DOC_KB], includeMemos: false, limit: 50, asOf: '2026-12-10',
    });
    expect(payload.chunks).toHaveLength(50);
    const call = db.chunkCalls().at(-1)!;
    expect(call.values[2]).toBe(50);
  });

  it('带时间 limit=50 且库数多时不超过 CANDIDATE_CAP=50', async () => {
    const db = new FakeDb();
    for (let index = 0; index < 60; index++) {
      db.chunkRows.push(chunkRow('UPLOAD'));
    }
    await searchInCategories(contextWith(db), {
      question: 'q', knowledgeBaseIds: [DOC_KB, OTHER_KB], includeMemos: true, limit: 50,
      recordedFrom: '2026-12-01',
    });
    expect(db.chunkCalls().at(-1)!.values[2]).toBe(50);
  });

  it('不带时间 limit=11：拒绝并指明不带时间最多 10 条（旧上限不变）', async () => {
    const db = new FakeDb();
    await expect(searchInCategories(contextWith(db), {
      question: 'q', knowledgeBaseIds: [DOC_KB], limit: 11,
    })).rejects.toMatchObject({ errorCode: 'INVALID_PARAMS' });
    await expect(searchInCategories(contextWith(db), {
      question: 'q', knowledgeBaseIds: [DOC_KB], limit: 11,
    })).rejects.toThrow(/最多 10 条/);
    expect(db.chunkCalls()).toHaveLength(0);
  });
});

describe('时间与范围响应（02·18.5/D56：serverNow/serverTimezone/includedMemos）', () => {
  it('两个检索工具都带响应级三字段，serverTimezone 固定 UTC', async () => {
    const before = Date.now();
    const db = new FakeDb();
    db.matchRows = [{ id: DOC_KB, name: '文档库', similarity: 0.9 }];
    db.chunkRows = [chunkRow('UPLOAD')];
    const auto = await searchAutoMatch(contextWith(db), { question: 'q', asOf: '2026-12-10' });
    const after = Date.now();
    expect(auto.serverTimezone).toBe('UTC');
    expect(new Date(auto.serverNow).getTime()).toBeGreaterThanOrEqual(before);
    expect(new Date(auto.serverNow).getTime()).toBeLessThanOrEqual(after);

    const db2 = new FakeDb();
    db2.chunkRows = [chunkRow('UPLOAD')];
    const inCategories = await searchInCategories(contextWith(db2),
      { question: 'q', knowledgeBaseIds: [DOC_KB], includeMemos: false, validFrom: '2026-12-01' });
    expect(inCategories.serverTimezone).toBe('UTC');
    expect(inCategories.includedMemos).toBe(false);
    expect(Number.isNaN(Date.parse(inCategories.serverNow))).toBe(false);
  });

  it('带时刻无时区：工具入口拒绝并指明参数名（在向量化/查库之前）', async () => {
    const db = new FakeDb();
    await expect(searchAutoMatch(contextWith(db), {
      question: 'q', asOf: '2026-12-10T23:59:59',
    })).rejects.toThrow(/asOf/);
    await expect(searchAutoMatch(contextWith(db), {
      question: 'q', asOf: '2026-12-10T23:59:59',
    })).rejects.toThrow(/时区/);
    expect(db.calls).toHaveLength(0);
  });

  it('日期型时间参数按配置时区换算（MCP_MEMO_TIMEZONE）', async () => {
    const db = new FakeDb();
    db.chunkRows = [chunkRow('UPLOAD')];
    await searchInCategories(contextWith(db, { memoTimezone: 'UTC' }),
      { question: 'q', knowledgeBaseIds: [DOC_KB], includeMemos: false, recordedFrom: '2026-12-10' });
    const call = db.chunkCalls().at(-1)!;
    expect((call.values[6] as Date).toISOString()).toBe('2026-12-10T00:00:00.000Z');
  });
});

describe('列出知识库（FR-O4：documentCount 不含备忘，另给 memoCount）', () => {
  it('按 SQL 行映射 documentCount 与 memoCount，备忘库文档数为 0', async () => {
    const db = new FakeDb();
    db.listRows = [
      { id: DOC_KB, name: '文档库', description: '文档', document_count: '3', memo_count: '0' },
      { id: MEMO_KB, name: '备忘', description: '随手记', document_count: '0', memo_count: '12' },
    ];
    const payload = await listAll(contextWith(db));
    expect(payload.count).toBe(2);
    expect(payload.knowledgeBases[0]).toMatchObject({ documentCount: 3, memoCount: 0 });
    expect(payload.knowledgeBases[1]).toMatchObject({ documentCount: 0, memoCount: 12 });
  });
});

describe('共享夹具与快照（02·18.8 分层：M5 工具层不改 s1–s27）', () => {
  interface SharedFixture {
    categories: { id: string; name: string }[];
    scenarios: { id: string }[];
  }
  interface SharedSnapshot {
    scenarios: { id: string; chunks: Record<string, unknown>[] }[];
  }
  function readJson<T>(name: string): T {
    const file = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'fixtures', name);
    return JSON.parse(readFileSync(file, 'utf8')) as T;
  }

  it('共享快照没有被 M5 重生成：仍是 s1–s27，原 6 场景行结构不变', () => {
    const fixture = readJson<SharedFixture>('kb-contract-fixture.json');
    const snapshot = readJson<SharedSnapshot>('contract-snapshot.json');
    expect(snapshot.scenarios.map((scenario) => scenario.id))
      .toEqual(fixture.scenarios.map((scenario) => scenario.id));
    expect(snapshot.scenarios).toHaveLength(27);
    // s1–s6 是原快照口径：只有 rank/similarity/kb/文档/标题/heading/content，没有 M5 工具字段。
    expect(Object.keys(snapshot.scenarios[0].chunks[0]).sort()).toEqual([
      'content', 'documentId', 'documentTitle', 'headingPath',
      'knowledgeBaseId', 'knowledgeBaseName', 'rank', 'similarity',
    ]);
  });

  it('共享夹具的备忘库编号被并入 includeMemos 的查询集合（自动匹配不当描述匹配项）', async () => {
    const fixture = readJson<SharedFixture>('kb-contract-fixture.json');
    const memo = fixture.categories.find((category) => category.name.includes('备忘'));
    const doc = fixture.categories.find((category) => category.name.includes('Java并发'));
    expect(memo).toBeDefined();
    expect(doc).toBeDefined();
    const db = new FakeDb();
    db.existingCategories = new Set([memo!.id, doc!.id]);
    db.matchRows = [{ id: doc!.id, name: doc!.name, similarity: 0.9 }];
    db.chunkRows = [chunkRow('MEMO')];
    const payload = await searchAutoMatch(contextWith(db, { memoCategoryId: memo!.id }), { question: 'q' });
    expect(searchedCategoryIds(db)).toEqual([doc!.id, memo!.id]);
    expect(payload.matchedKnowledgeBases?.map((item) => item.id)).toEqual([doc!.id]);
    expect(payload.includedMemos).toBe(true);
  });
});

describe('ToolError 语义', () => {
  it('limit 越界用 INVALID_PARAMS（不是 SQL_FAILED）', async () => {
    const db = new FakeDb();
    let error: unknown;
    try {
      await searchInCategories(contextWith(db), { question: 'q', knowledgeBaseIds: [DOC_KB], limit: 51 });
    } catch (caught: unknown) {
      error = caught;
    }
    expect(error).toBeInstanceOf(ToolError);
    expect((error as ToolError).errorCode).toBe('INVALID_PARAMS');
  });
});

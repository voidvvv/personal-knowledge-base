import { describe, expect, it } from 'vitest';
import {
  candidateLimitFor,
  dedupAndRank,
  listKnowledgeBases,
  roundSimilarity,
  toVectorLiteral,
} from '../../src/retrieval';
import { ToolError, categoryNotFoundMessage, NO_MATCH_MESSAGE } from '../../src/errors';
import type { DbClient } from '../../src/db';

function fact(id: string): import('../../src/retrieval').MemoFactRow {
  return {
    factId: id,
    documentId: 'doc-1',
    subjectKey: '项目甲',
    attributeKey: '值班电话',
    valueType: 'PHONE',
    valueText: '13800000000',
    validFrom: '2026-01-01T00:00:00.000Z',
    validUntil: null,
    recordedAt: '2026-01-01T00:00:00.000Z',
    sourceRevision: 0,
    evidenceStart: 0,
    evidenceEnd: 4,
    evidenceText: '原文',
  };
}

function chunk(rank: number, content: string, similarity: number): import('../../src/retrieval').RetrievedChunk {
  return {
    rank: 0,
    similarity,
    knowledgeBaseId: 'kb-' + (rank % 2 === 0 ? 'b' : 'a'),
    knowledgeBaseName: rank % 2 === 0 ? '库B' : '库A',
    documentId: 'doc-' + rank,
    documentTitle: '文档' + rank,
    headingPath: '标题/小节' + rank,
    content,
    sourceType: 'UPLOAD',
    recordedAt: '2026-06-15T00:00:00.000Z',
    documentVersion: 0,
    memoValidFrom: null,
    memoValidUntil: null,
    occurredAt: null,
    memoUpdatedAt: null,
    memoSupersededBy: null,
    memoSupersededAt: null,
    memoImageCount: 0,
    hasDocuments: false,
    facts: [],
  };
}

describe('检索结果映射与 16.9 约定', () => {
  it('候选放大：min(RAG_CANDIDATE_LIMIT × 库数, 50)', () => {
    expect(candidateLimitFor(1, 10)).toBe(10);
    expect(candidateLimitFor(3, 10)).toBe(30);
    expect(candidateLimitFor(10, 10)).toBe(50);
    expect(() => candidateLimitFor(0, 10)).toThrow(ToolError);
  });

  it('带 limit 50 时候选同步放大，但不超过 CANDIDATE_CAP=50', () => {
    expect(candidateLimitFor(1, 10, 50)).toBe(50);
    expect(candidateLimitFor(2, 10, 50)).toBe(50);
    expect(candidateLimitFor(1, 10, 20)).toBe(20);
    // 原公式已经更大的场景保持原值（不外缩）。
    expect(candidateLimitFor(3, 10, 20)).toBe(30);
  });

  it('列出知识库：documentCount 与 memoCount 分开映射（FR-O4）', async () => {
    const client: DbClient = {
      async query<T>(): Promise<T[]> {
        return [
          { id: 'c1', name: '库一', description: null, document_count: '3', memo_count: '10' },
          { id: 'c2', name: '备忘库', description: '备忘', document_count: '0', memo_count: '12' },
        ] as unknown as T[];
      },
      async end(): Promise<void> { /* 单元测试不连库 */ },
    };
    const summaries = await listKnowledgeBases(client);
    expect(summaries).toEqual([
      { id: 'c1', name: '库一', description: null, documentCount: 3, memoCount: 10 },
      { id: 'c2', name: '备忘库', description: '备忘', documentCount: 0, memoCount: 12 },
    ]);
  });

  it('去重保第一条并重编 rank（SQL 已按 similarity DESC, id ASC 排序）', () => {
    const rows = [chunk(1, '相同内容', 0.9), chunk(2, '相同内容', 0.7), chunk(3, '另一条', 0.5)];
    const result = dedupAndRank(rows);
    expect(result).toHaveLength(2);
    expect(result[0]).toMatchObject({ rank: 1, similarity: 0.9, content: '相同内容' });
    expect(result[1]).toMatchObject({ rank: 2, similarity: 0.5, content: '另一条' });
  });

  it('去重身份保留备忘的版本/区间/事实，且在最终 topK 之前截断', () => {
    const base = { ...chunk(1, '同一段文案', 0.99), sourceType: 'MEMO' };
    const v0 = { ...base, documentVersion: 0 };
    const v1 = { ...base, documentVersion: 1 };
    expect(dedupAndRank([v0, v1], 5)).toHaveLength(2);
    const closed = { ...base, memoValidUntil: '2026-02-01T00:00:00.000Z' };
    expect(dedupAndRank([base, closed], 5)).toHaveLength(2);
    const withFact = { ...base, facts: [fact('11111111-1111-4111-8111-111111111111')] };
    expect(dedupAndRank([base, withFact], 5)).toHaveLength(2);
    // 重复候选先占位，去重后再截 topK：后面那条不同内容仍进来
    const rows = [v0, { ...v0 }, { ...chunk(2, '后面那条', 0.5), sourceType: 'MEMO' }];
    expect(dedupAndRank(rows, 2).map((row) => row.content)).toEqual(['同一段文案', '后面那条']);
  });

  it('相似度四舍五入到 6 位（快照口径）', () => {
    expect(roundSimilarity(0.123456789)).toBe(0.123457);
    expect(roundSimilarity(1)).toBe(1);
  });

  it('向量字面量 [a,b,c]', () => {
    expect(toVectorLiteral([1, 0.5, 0])).toBe('[1,0.5,0]');
  });

  it('16.4 错误文案照表', () => {
    expect(NO_MATCH_MESSAGE).toContain('未匹配到知识库');
    expect(NO_MATCH_MESSAGE).toContain('list_knowledge_bases');
    expect(categoryNotFoundMessage(['x', 'y'])).toContain('知识库不存在：x, y');
    expect(categoryNotFoundMessage(['x'])).toContain('list_knowledge_bases 查询有效');
  });
});

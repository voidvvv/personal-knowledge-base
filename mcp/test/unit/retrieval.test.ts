import { describe, expect, it } from 'vitest';
import {
  candidateLimitFor,
  dedupAndRank,
  roundSimilarity,
  toVectorLiteral,
} from '../../src/retrieval';
import { ToolError, categoryNotFoundMessage, NO_MATCH_MESSAGE } from '../../src/errors';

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
  };
}

describe('检索结果映射与 16.9 约定', () => {
  it('候选放大：min(RAG_CANDIDATE_LIMIT × 库数, 50)', () => {
    expect(candidateLimitFor(1, 10)).toBe(10);
    expect(candidateLimitFor(3, 10)).toBe(30);
    expect(candidateLimitFor(10, 10)).toBe(50);
    expect(() => candidateLimitFor(0, 10)).toThrow(ToolError);
  });

  it('去重保第一条并重编 rank（SQL 已按 similarity DESC, id ASC 排序）', () => {
    const rows = [chunk(1, '相同内容', 0.9), chunk(2, '相同内容', 0.7), chunk(3, '另一条', 0.5)];
    const result = dedupAndRank(rows);
    expect(result).toHaveLength(2);
    expect(result[0]).toMatchObject({ rank: 1, similarity: 0.9, content: '相同内容' });
    expect(result[1]).toMatchObject({ rank: 2, similarity: 0.5, content: '另一条' });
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

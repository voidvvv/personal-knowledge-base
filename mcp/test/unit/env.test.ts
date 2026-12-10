import { describe, expect, it } from 'vitest';
import { parseConfig, type Env } from '../../src/env';

function envWith(overrides: Partial<Env>): Env {
  return {
    HYPERDRIVE: { connectionString: '' },
    ZAI_API_KEY: 'k',
    MCP_ALLOWED_ORIGINS: '',
    KB_MATCH_TOP_N: undefined,
    KB_MATCH_MIN_SIMILARITY: undefined,
    RAG_TOP_K: undefined,
    RAG_MIN_SIMILARITY: undefined,
    RAG_MEMO_MIN_SIMILARITY: undefined,
    RAG_MEMO_MAX_IN_CONTEXT: undefined,
    RAG_CANDIDATE_LIMIT: undefined,
    MCP_RATE_LIMIT_PER_MIN: undefined,
    ...overrides,
  } as Env;
}

describe('配置解析（02·16.3/16.4 参数表）', () => {
  it('缺省值：topN=3、matchSim=0.5、topK=5、minSim=0.5、candidate=10、rate=60', () => {
    const config = parseConfig(envWith({}));
    expect(config).toEqual({
      matchTopN: 3,
      matchMinSimilarity: 0.5,
      ragTopK: 5,
      ragMinSimilarity: 0.5,
      ragMemoMinSimilarity: 0.5,
      ragMemoMaxInContext: 0,
      ragCandidateLimit: 10,
      rateLimitPerMin: 60,
      embeddingModel: 'embedding-3',
      embeddingDimensions: 1024,
    });
  });

  it('向量模型对齐仓库配置：缺失时用默认，显式配置生效', () => {
    const config = parseConfig(envWith({ EMBEDDING_MODEL: 'embedding-2', EMBEDDING_DIMENSIONS: '512' }));
    expect(config.embeddingModel).toBe('embedding-2');
    expect(config.embeddingDimensions).toBe(512);
    expect(() => parseConfig(envWith({ EMBEDDING_DIMENSIONS: '0' })))
      .toThrow(/EMBEDDING_DIMENSIONS/);
  });

  it('超范围的配置报错并带变量名', () => {
    expect(() => parseConfig(envWith({ RAG_TOP_K: '0' }))).toThrow(/RAG_TOP_K/);
    expect(() => parseConfig(envWith({ KB_MATCH_MIN_SIMILARITY: '1.5' }))).toThrow(/KB_MATCH_MIN_SIMILARITY/);
    expect(() => parseConfig(envWith({ RAG_MEMO_MIN_SIMILARITY: '1.5' }))).toThrow(/RAG_MEMO_MIN_SIMILARITY/);
    expect(() => parseConfig(envWith({ RAG_MEMO_MAX_IN_CONTEXT: '-1' }))).toThrow(/RAG_MEMO_MAX_IN_CONTEXT/);
    expect(() => parseConfig(envWith({ RAG_MEMO_MAX_IN_CONTEXT: '1.5' }))).toThrow(/RAG_MEMO_MAX_IN_CONTEXT/);
    expect(() => parseConfig(envWith({ MCP_RATE_LIMIT_PER_MIN: 'abc' }))).toThrow(/MCP_RATE_LIMIT_PER_MIN/);
  });
});

import { describe, expect, it } from 'vitest';
import { DEFAULT_MEMO_CATEGORY_ID, DEFAULT_MEMO_TIMEZONE, parseConfig, type Env } from '../../src/env';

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
    MEMO_CATEGORY_ID: undefined,
    MCP_MEMO_TIMEZONE: undefined,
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
      memoCategoryId: DEFAULT_MEMO_CATEGORY_ID,
      memoTimezone: DEFAULT_MEMO_TIMEZONE,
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

  it('备忘库编号：默认预置 UUID，显式配置生效，非 UUID 报错并带变量名', () => {
    expect(parseConfig(envWith({})).memoCategoryId).toBe(DEFAULT_MEMO_CATEGORY_ID);
    const custom = '44444444-4444-4444-8444-444444444444';
    expect(parseConfig(envWith({ MEMO_CATEGORY_ID: custom })).memoCategoryId).toBe(custom);
    expect(() => parseConfig(envWith({ MEMO_CATEGORY_ID: 'not-a-uuid' })))
      .toThrow(/MEMO_CATEGORY_ID/);
  });

  it('时区基准：默认 Asia/Shanghai，显式配置生效，非法时区报错并带变量名', () => {
    expect(parseConfig(envWith({})).memoTimezone).toBe('Asia/Shanghai');
    expect(parseConfig(envWith({ MCP_MEMO_TIMEZONE: 'UTC' })).memoTimezone).toBe('UTC');
    expect(() => parseConfig(envWith({ MCP_MEMO_TIMEZONE: 'Not/AZone' })))
      .toThrow(/MCP_MEMO_TIMEZONE/);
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

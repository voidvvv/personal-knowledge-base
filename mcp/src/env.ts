// Worker 环境绑定与配置解析（02·16.2/16.4 参数表）。
/** 17.2.3：预置“备忘”知识库的固定编号（V7 插入）；可用 MEMO_CATEGORY_ID 覆盖（18.4）。 */
export const DEFAULT_MEMO_CATEGORY_ID = '9c4e2a7b-1f3d-4b5a-8c6e-2d7f9a1b3c5e';
/** 18.3/D52：只给日期的时间参数按这个时区换算，默认北京时间（Asia/Shanghai）。 */
export const DEFAULT_MEMO_TIMEZONE = 'Asia/Shanghai';

export interface Env {
  // Hyperdrive 绑定（本地 dev 为本地模拟，读环境变量连接串）。
  HYPERDRIVE: { connectionString: string };
  ZAI_API_KEY: string;
  MCP_ALLOWED_ORIGINS: string;
  KB_MATCH_TOP_N: string;
  KB_MATCH_MIN_SIMILARITY: string;
  RAG_TOP_K: string;
  RAG_MIN_SIMILARITY: string;
  RAG_CANDIDATE_LIMIT: string;
  RAG_MEMO_MIN_SIMILARITY: string;
  RAG_MEMO_MAX_IN_CONTEXT: string;
  MCP_RATE_LIMIT_PER_MIN: string;
  MCP_WIKI_ENABLED?: string;
  /** 18.4：预置备忘知识库编号；缺省用 17.2.3 的固定值。 */
  MEMO_CATEGORY_ID?: string;
  /** 18.3/D52：日期型时间参数的换算基准；缺省 Asia/Shanghai。 */
  MCP_MEMO_TIMEZONE?: string;
  /** docs/05 §2.6：与主应用 app.zhipu.embedding-model / embedding-dimensions 对齐的仓库配置。 */
  EMBEDDING_MODEL?: string;
  EMBEDDING_DIMENSIONS?: string;
}

// 解析后的运行配置（数字参数带默认值与边界校验，02·16.3/16.4）。
export interface McpConfig {
  matchTopN: number;
  matchMinSimilarity: number;
  ragTopK: number;
  ragMinSimilarity: number;
  ragMemoMinSimilarity: number;
  ragMemoMaxInContext: number;
  ragCandidateLimit: number;
  rateLimitPerMin: number;
  wikiEnabled?: boolean;
  memoCategoryId: string;
  memoTimezone: string;
  embeddingModel: string;
  embeddingDimensions: number;
}

function parseNumberVar(raw: string | undefined, name: string, fallback: number): number {
  const value = raw === undefined || raw === '' ? fallback : Number(raw);
  if (!Number.isFinite(value)) {
    throw new Error(`配置项 ${name} 不是合法数字: ${String(raw)}`);
  }
  return value;
}

function requireRange(value: number, min: number, max: number, name: string): number {
  if (value < min || value > max) {
    throw new Error(`配置项 ${name} 超出范围 [${min}, ${max}]: ${value}`);
  }
  return value;
}

/** "0，或正整数"（17.11）：整数且不小于 0。 */
function requireNonNegativeInt(value: number, name: string): number {
  if (!Number.isInteger(value) || value < 0) {
    throw new Error(`配置项 ${name} 须为 0 或正整数: ${value}`);
  }
  return value;
}

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** 18.4：备忘库编号必须是 UUID（会进 SQL 的 uuid[] 参数，格式错直接报配置错）。 */
function parseUuidVar(raw: string | undefined, name: string, fallback: string): string {
  const value = raw === undefined || raw === '' ? fallback : raw;
  if (!UUID_PATTERN.test(value)) {
    throw new Error(`配置项 ${name} 不是合法 UUID: ${value}`);
  }
  return value;
}

/** 18.3/D52：时区基准必须是运行时能识别的 IANA 时区；启动时校验，避免运行时才炸。 */
function parseTimeZoneVar(raw: string | undefined, name: string, fallback: string): string {
  const value = raw === undefined || raw === '' ? fallback : raw;
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: value });
  } catch {
    throw new Error(`配置项 ${name} 不是合法的 IANA 时区: ${value}`);
  }
  return value;
}

export function parseConfig(env: Env): McpConfig {
  return {
    matchTopN: requireRange(parseNumberVar(env.KB_MATCH_TOP_N, 'KB_MATCH_TOP_N', 3), 1, 50, 'KB_MATCH_TOP_N'),
    matchMinSimilarity: requireRange(parseNumberVar(env.KB_MATCH_MIN_SIMILARITY, 'KB_MATCH_MIN_SIMILARITY', 0.5), 0, 1, 'KB_MATCH_MIN_SIMILARITY'),
    ragTopK: requireRange(parseNumberVar(env.RAG_TOP_K, 'RAG_TOP_K', 5), 1, 10, 'RAG_TOP_K'),
    ragMinSimilarity: requireRange(parseNumberVar(env.RAG_MIN_SIMILARITY, 'RAG_MIN_SIMILARITY', 0.5), 0, 1, 'RAG_MIN_SIMILARITY'),
    ragMemoMinSimilarity: requireRange(parseNumberVar(env.RAG_MEMO_MIN_SIMILARITY, 'RAG_MEMO_MIN_SIMILARITY', 0.5), 0, 1, 'RAG_MEMO_MIN_SIMILARITY'),
    ragMemoMaxInContext: requireNonNegativeInt(parseNumberVar(env.RAG_MEMO_MAX_IN_CONTEXT, 'RAG_MEMO_MAX_IN_CONTEXT', 0), 'RAG_MEMO_MAX_IN_CONTEXT'),
    ragCandidateLimit: requireRange(parseNumberVar(env.RAG_CANDIDATE_LIMIT, 'RAG_CANDIDATE_LIMIT', 10), 1, 50, 'RAG_CANDIDATE_LIMIT'),
    ...(env.MCP_WIKI_ENABLED === 'true' ? { wikiEnabled: true } : {}),
    rateLimitPerMin: requireRange(parseNumberVar(env.MCP_RATE_LIMIT_PER_MIN, 'MCP_RATE_LIMIT_PER_MIN', 60), 1, 100000, 'MCP_RATE_LIMIT_PER_MIN'),
    memoCategoryId: parseUuidVar(env.MEMO_CATEGORY_ID, 'MEMO_CATEGORY_ID', DEFAULT_MEMO_CATEGORY_ID),
    memoTimezone: parseTimeZoneVar(env.MCP_MEMO_TIMEZONE, 'MCP_MEMO_TIMEZONE', DEFAULT_MEMO_TIMEZONE),
    // docs/05 §2.6：默认与主应用一致；不在代码里硬编码成不可配置的常量。
    embeddingModel: env.EMBEDDING_MODEL === undefined || env.EMBEDDING_MODEL === ''
      ? 'embedding-3'
      : env.EMBEDDING_MODEL,
    embeddingDimensions: requireRange(
      parseNumberVar(env.EMBEDDING_DIMENSIONS, 'EMBEDDING_DIMENSIONS', 1024), 1, 8192, 'EMBEDDING_DIMENSIONS'),
  };
}

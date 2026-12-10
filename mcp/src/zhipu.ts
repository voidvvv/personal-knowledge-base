import { ToolError, ZHIPU_AUTH_MESSAGE, ZHIPU_UNAVAILABLE_MESSAGE } from './errors';
// 智谱向量化（02·16.7）：embedding-3、1024 维、15 秒超时、429/5xx/网络错误重试 1 次。
export interface EmbedClient {
  embed(question: string): Promise<number[]>;
}

const EMBEDDINGS_URL = 'https://open.bigmodel.cn/api/paas/v4/embeddings';
/** 仓库默认；运行时由 env 的 EMBEDDING_MODEL / EMBEDDING_DIMENSIONS 注入（docs/05 §2.6）。 */
const DEFAULT_MODEL = 'embedding-3';
const DEFAULT_DIMENSIONS = 1024;
const TIMEOUT_MS = 15_000;
const RETRY_BACKOFF_MS = 1_000;
const MAX_RETRIES = 1;
const QUESTION_MAX_CHARS = 4000;

export const DIMENSION_MISMATCH = '向量化服务返回维度异常';

type ZhipuErrorKind = 'auth' | 'unavailable' | 'invalid';

class ZhipuError extends Error {
  readonly kind: ZhipuErrorKind;
  readonly status: number | null;

  constructor(kind: ZhipuErrorKind, message: string, status: number | null) {
    super(message);
    this.name = 'ZhipuError';
    this.kind = kind;
    this.status = status;
  }
}

export function createEmbedClient(apiKey: string, model: string = DEFAULT_MODEL,
    dimensions: number = DEFAULT_DIMENSIONS): EmbedClient {
  return {
    async embed(question: string): Promise<number[]> {
      validateQuestion(question);
      let lastError: ZhipuError | null = null;
      for (let attempt = 0; attempt <= MAX_RETRIES; attempt++) {
        try {
          return await embedOnce(apiKey, model, dimensions, question);
        } catch (error: unknown) {
          const zhipuError = asZhipuError(error);
          lastError = zhipuError;
          if (zhipuError.kind !== 'unavailable' || attempt >= MAX_RETRIES) {
            break;
          }
          await sleep(RETRY_BACKOFF_MS);
        }
      }
      throw toToolError(lastError as ZhipuError);
    },
  };
}

async function embedOnce(apiKey: string, model: string, dimensions: number,
    question: string): Promise<number[]> {
  const response = await fetch(EMBEDDINGS_URL, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${apiKey}`,
    },
    body: JSON.stringify({ model, input: [question], dimensions }),
    signal: AbortSignal.timeout(TIMEOUT_MS),
  });
  if (response.status === 401 || response.status === 402) {
    throw new ZhipuError('auth', `HTTP ${response.status}`, response.status);
  }
  if (response.status === 429 || response.status >= 500) {
    throw new ZhipuError('unavailable', `HTTP ${response.status}`, response.status);
  }
  if (!response.ok) {
    throw new ZhipuError('invalid', `HTTP ${response.status}`, response.status);
  }
  return parseEmbedding(await response.json(), dimensions);
}

function validateQuestion(question: string): void {
  if (question === '' || question.length > QUESTION_MAX_CHARS) {
    throw new ToolError('INVALID_PARAMS', 'question 长度须为 1-4000 字符');
  }
}

function parseEmbedding(payload: unknown, dimensions: number): number[] {
  const root = asRecord(payload);
  const data = root['data'];
  if (!Array.isArray(data) || data.length !== 1) {
    throw new ZhipuError('invalid', '响应缺少 data 数组', null);
  }
  const embedding = asRecord(data[0] as unknown)['embedding'];
  if (!Array.isArray(embedding) || embedding.length !== dimensions) {
    throw new ZhipuError('invalid', DIMENSION_MISMATCH, null);
  }
  const vector: number[] = [];
  for (const value of embedding) {
    if (typeof value !== 'number' || !Number.isFinite(value)) {
      throw new ZhipuError('invalid', DIMENSION_MISMATCH, null);
    }
    vector.push(value);
  }
  return vector;
}

function asRecord(value: unknown): Record<string, unknown> {
  if (value === null || typeof value !== 'object') {
    throw new ZhipuError('invalid', '响应不是 JSON 对象', null);
  }
  return value as Record<string, unknown>;
}

function asZhipuError(error: unknown): ZhipuError {
  return error instanceof ZhipuError ? error : new ZhipuError('unavailable', '网络异常或超时', null);
}

function toToolError(error: ZhipuError): ToolError {
  if (error.kind === 'auth') {
    return new ToolError('ZHIPU_AUTH_ERROR', ZHIPU_AUTH_MESSAGE);
  }
  if (error.kind === 'unavailable' || error.kind === 'invalid') {
    return new ToolError('ZHIPU_UNAVAILABLE', ZHIPU_UNAVAILABLE_MESSAGE);
  }
  return new ToolError('ZHIPU_UNAVAILABLE', ZHIPU_UNAVAILABLE_MESSAGE);
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

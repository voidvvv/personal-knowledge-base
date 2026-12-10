// 无状态 MCP 服务（02·16.3）：createMcpHandler 传工厂函数，每请求新建 McpServer。
// 工具执行 + 16.8 运行日志（ctx.waitUntil 异步写，不阻塞响应）。
import { McpServer } from '@modelcontextprotocol/server';
import type { EmbedClient } from './zhipu';
import {
  candidateLimitFor,
  filterExistingCategories,
  listKnowledgeBases,
  matchCategories,
  searchChunksInCategories,
  type MemoFactRow,
  type RetrievedChunk,
} from './retrieval';
import {
  categoryNotFoundMessage,
  NO_MATCH_MESSAGE,
  SQL_FAILED_MESSAGE,
  ToolError,
} from './errors';
import {
  LIST_DESCRIPTION,
  listSchema,
  SEARCH_IN_DESCRIPTION,
  SEARCH_DESCRIPTION,
  searchInSchema,
  searchSchema,
  TOOL_LIST,
  TOOL_SEARCH,
  TOOL_SEARCH_IN,
} from './tools';
import { writeCallLog, type CallLogEntry } from './call-log';
import type { McpConfig } from './env';
import type { DbClient } from './db';

export interface ToolRequestContext {
  client: DbClient;
  clientEnd: () => Promise<void>;
  embed: EmbedClient;
  config: McpConfig;
  tokenLabel: string;
  connectionString: string;
  waitUntil: (promise: Promise<unknown>) => void;
}

interface MatchedCategoryPayload {
  id: string;
  name: string;
  similarity: number;
}

/** 工具出参的切片形状（16.4 + docs/05 §2.4）：带来源类型、记录时间与可见事实。 */
interface ToolChunk {
  rank: number;
  similarity: number;
  knowledgeBaseId: string;
  knowledgeBaseName: string;
  documentId: string;
  documentTitle: string;
  headingPath: string;
  content: string;
  sourceType: string;
  recordedAt: string | null;
  /** docs/05 §8：事件发生时间；老数据为空表示未知。 */
  occurredAt: string | null;
  facts: MemoFactRow[];
}

/** docs/05 §2.5：可选时间参数；不传时维持原来的「当前」语义。 */
interface TimeArgs {
  asOf?: string;
  timeField?: 'recorded' | 'valid' | 'event' | 'unknown';
  recordedFrom?: string;
  recordedUntil?: string;
  validFrom?: string;
  validUntil?: string;
  occurredFrom?: string;
  occurredUntil?: string;
}

interface SearchArgs extends TimeArgs {
  question: string;
  limit?: number;
}

interface SearchInArgs extends TimeArgs {
  question: string;
  knowledgeBaseIds: string[];
  limit?: number;
}

interface SearchPayload {
  matchedKnowledgeBases?: MatchedCategoryPayload[];
  chunks: ToolChunk[];
  message: string | null;
}

interface ListPayload {
  knowledgeBases: { id: string; name: string; description: string | null; documentCount: number }[];
  count: number;
}

/** 17.6.4：配置默认 0 表示不限；SQL 的 :memoMax 传 NULL。 */
function memoMaxOrNull(configured: number): number | null {
  return configured > 0 ? configured : null;
}

/** 工具出参带上来源类型、记录时间与可见事实（docs/05 §2.4/§2.6）。 */
function toToolChunks(chunks: readonly RetrievedChunk[]): ToolChunk[] {
  return chunks.map((chunk) => ({
    rank: chunk.rank,
    similarity: chunk.similarity,
    knowledgeBaseId: chunk.knowledgeBaseId,
    knowledgeBaseName: chunk.knowledgeBaseName,
    documentId: chunk.documentId,
    documentTitle: chunk.documentTitle,
    headingPath: chunk.headingPath,
    content: chunk.content,
    sourceType: chunk.sourceType,
    recordedAt: chunk.recordedAt,
    occurredAt: chunk.occurredAt,
    facts: chunk.facts,
  }));
}

/** 北京时间日期（YYYY-MM-DD）或带时区的 ISO 时刻 → Date；日期按当天 00:00 / 次日 00:00 换算。 */
function parseTimeParam(raw: string | undefined, role: 'point' | 'from' | 'until'): Date | null {
  if (raw === undefined || raw === '') {
    return null;
  }
  if (/^\d{4}-\d{2}-\d{2}$/.test(raw)) {
    const base = Date.parse(raw + 'T00:00:00+08:00');
    if (Number.isNaN(base)) {
      throw new ToolError('INVALID_PARAMS', `时间参数不合法：${raw}`);
    }
    if (role === 'until') {
      return new Date(base + 24 * 3600 * 1000);
    }
    if (role === 'point') {
      return new Date(base + 24 * 3600 * 1000 - 1000);
    }
    return new Date(base);
  }
  const parsed = Date.parse(raw);
  if (Number.isNaN(parsed)) {
    throw new ToolError('INVALID_PARAMS', `时间参数不合法：${raw}`);
  }
  return new Date(parsed);
}

export function resolveTime(args: TimeArgs): {
  asOf: Date;
  asOfDayStart: Date;
  rangeFrom: Date | null;
  rangeUntil: Date | null;
  validRangeFrom: Date | null;
  validRangeUntil: Date | null;
  occurredRangeFrom: Date | null;
  occurredRangeUntil: Date | null;
  historyMode: boolean;
} {
  const asOf = args.timeField === 'unknown'
    ? new Date()
    : parseTimeParam(args.asOf, 'point') ?? new Date();
  const dateOnly = args.asOf !== undefined && /^\d{4}-\d{2}-\d{2}$/.test(args.asOf);
  const asOfDayStart = dateOnly ? parseTimeParam(args.asOf, 'from') ?? asOf : asOf;
  const eventMode = args.timeField === 'event';
  if (eventMode) {
    const explicitFrom = parseTimeParam(args.occurredFrom, 'from');
    const explicitUntil = parseTimeParam(args.occurredUntil, 'until');
    const pointFrom = dateOnly ? asOfDayStart : asOf;
    const pointUntil = dateOnly
      ? new Date((parseTimeParam(args.asOf, 'from') ?? asOf).getTime() + 24 * 3600 * 1000)
      : new Date(asOf.getTime() + 1000);
    return {
      asOf,
      asOfDayStart,
      rangeFrom: null,
      rangeUntil: null,
      validRangeFrom: null,
      validRangeUntil: null,
      occurredRangeFrom: explicitFrom ?? (args.asOf !== undefined ? pointFrom : null),
      occurredRangeUntil: explicitUntil ?? (args.asOf !== undefined ? pointUntil : null),
      historyMode: false,
    };
  }
  // 已部署契约的旧调用：没有 timeField 时，validFrom/validUntil 继续当作记录时间范围用
  // （e896f82 起的行为，旧客户端不需要知道新参数）。一旦显式给了 timeField，
  // recorded 范围就只认 recordedFrom/recordedUntil，绝不由 validFrom/validUntil 隐式填充。
  const legacyRecordedFallback = args.timeField === undefined;
  const validMode = args.timeField === 'valid';
  return {
    asOf,
    asOfDayStart,
    rangeFrom: parseTimeParam(args.recordedFrom, 'from')
      ?? (legacyRecordedFallback ? parseTimeParam(args.validFrom, 'from') : null),
    rangeUntil: parseTimeParam(args.recordedUntil, 'until')
      ?? (legacyRecordedFallback ? parseTimeParam(args.validUntil, 'until') : null),
    validRangeFrom: validMode
      ? parseTimeParam(args.validFrom, 'from') : null,
    validRangeUntil: validMode
      ? parseTimeParam(args.validUntil, 'until') : null,
    occurredRangeFrom: null,
    occurredRangeUntil: null,
    historyMode: false,
  };
}

export function createKbMcpServer(context: ToolRequestContext): McpServer {
  const server = new McpServer({ name: 'kb-mcp', version: '0.1.0' });
  server.registerTool(TOOL_SEARCH, {
    description: SEARCH_DESCRIPTION,
    inputSchema: searchSchema,
  }, (args) => runTool(context, TOOL_SEARCH, args.question, () => searchAutoMatch(context, args)));
  server.registerTool(TOOL_SEARCH_IN, {
    description: SEARCH_IN_DESCRIPTION,
    inputSchema: searchInSchema,
  }, (args) => runTool(context, TOOL_SEARCH_IN, args.question, () => searchInCategories(context, args)));
  server.registerTool(TOOL_LIST, {
    description: LIST_DESCRIPTION,
    inputSchema: listSchema,
  }, () => runTool(context, TOOL_LIST, null, () => listAll(context)));
  return server;
}

async function searchAutoMatch(context: ToolRequestContext, args: SearchArgs): Promise<SearchPayload> {
  const vector = await context.embed.embed(args.question);
  const matched = await matchCategories(context.client, {
    queryVector: vector,
    topN: context.config.matchTopN,
    minSimilarity: context.config.matchMinSimilarity,
    embeddingModel: context.config.embeddingModel,
  });
  if (matched.length === 0) {
    return { matchedKnowledgeBases: [], chunks: [], message: NO_MATCH_MESSAGE };
  }
  const topK = args.limit ?? context.config.ragTopK;
  const time = resolveTime(args);
  const chunks = await searchChunksInCategories(context.client, {
    categoryIds: matched.map((item) => item.id),
    queryVector: vector,
    candidateLimit: candidateLimitFor(matched.length, context.config.ragCandidateLimit),
    minSimilarity: context.config.ragMinSimilarity,
    memoMinSimilarity: context.config.ragMemoMinSimilarity,
    memoMax: memoMaxOrNull(context.config.ragMemoMaxInContext),
    asOf: time.asOf,
    asOfDayStart: time.asOfDayStart,
    rangeFrom: time.rangeFrom,
    rangeUntil: time.rangeUntil,
    topK,
    embeddingModel: context.config.embeddingModel,
    validRangeFrom: time.validRangeFrom,
    validRangeUntil: time.validRangeUntil,
    occurredFrom: time.occurredRangeFrom,
    occurredUntil: time.occurredRangeUntil,
    historyMode: time.historyMode,
  });
  return { matchedKnowledgeBases: matched, chunks: toToolChunks(chunks), message: null };
}

async function searchInCategories(context: ToolRequestContext, args: SearchInArgs): Promise<SearchPayload> {
  const missing = await filterExistingCategories(context.client, args.knowledgeBaseIds);
  if (missing.length > 0) {
    throw new ToolError('KB_NOT_FOUND', categoryNotFoundMessage(missing));
  }
  const vector = await context.embed.embed(args.question);
  const topK = args.limit ?? context.config.ragTopK;
  const time = resolveTime(args);
  const chunks = await searchChunksInCategories(context.client, {
    categoryIds: args.knowledgeBaseIds,
    queryVector: vector,
    candidateLimit: candidateLimitFor(args.knowledgeBaseIds.length, context.config.ragCandidateLimit),
    minSimilarity: context.config.ragMinSimilarity,
    memoMinSimilarity: context.config.ragMemoMinSimilarity,
    memoMax: memoMaxOrNull(context.config.ragMemoMaxInContext),
    asOf: time.asOf,
    asOfDayStart: time.asOfDayStart,
    rangeFrom: time.rangeFrom,
    rangeUntil: time.rangeUntil,
    topK,
    embeddingModel: context.config.embeddingModel,
    validRangeFrom: time.validRangeFrom,
    validRangeUntil: time.validRangeUntil,
    occurredFrom: time.occurredRangeFrom,
    occurredUntil: time.occurredRangeUntil,
    historyMode: time.historyMode,
  });
  return { chunks: toToolChunks(chunks), message: null };
}

async function listAll(context: ToolRequestContext): Promise<ListPayload> {
  const knowledgeBases = await listKnowledgeBases(context.client);
  return { knowledgeBases, count: knowledgeBases.length };
}

interface ToolResult {
  [key: string]: unknown;
  content: { type: 'text'; text: string }[];
  isError: boolean;
}

/** 工具执行外壳：计时、错误转 isError 文本、waitUntil 异步写一行调用日志（16.8）。
 * SSE 响应先于工具执行返回，pg 客户端由工具收尾关闭（clientEnd 幂等，见 db.ts）。 */
async function runTool(context: ToolRequestContext, toolName: string, question: string | null, work: () => Promise<unknown>): Promise<ToolResult> {
  const startedAt = Date.now();
  try {
    const payload = await work();
    logAfterResponse(context, toolName, 'OK', startedAt, null, null, question);
    return { content: [{ type: 'text', text: JSON.stringify(payload) }], isError: false };
  } catch (error: unknown) {
    const toolError = error instanceof ToolError ? error : new ToolError('SQL_FAILED', SQL_FAILED_MESSAGE);
    logAfterResponse(context, toolName, 'FAILED', startedAt, toolError.errorCode, toolError.message, question);
    return { content: [{ type: 'text', text: toolError.message }], isError: true };
  } finally {
    await context.clientEnd();
  }
}

function logAfterResponse(context: ToolRequestContext, toolName: string, status: 'OK' | 'FAILED',
    startedAt: number, errorCode: string | null, errorMessage: string | null, question: string | null): void {
  const entry: CallLogEntry = {
    tokenLabel: context.tokenLabel,
    toolName,
    status,
    durationMs: Date.now() - startedAt,
    errorCode,
    errorMessage,
    questionSnippet: question,
  };
  context.waitUntil(writeCallLog(context.connectionString, entry));
}

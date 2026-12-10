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

/** 工具出参的切片形状（16.4，里程碑五之前不变）；不带 sourceType/recordedAt。 */
interface ToolChunk {
  rank: number;
  similarity: number;
  knowledgeBaseId: string;
  knowledgeBaseName: string;
  documentId: string;
  documentTitle: string;
  headingPath: string;
  content: string;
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

/** 里程碑五之前工具出参保持原 8 字段（18.2：出参变化归工具定义批次）；契约快照用全字段。 */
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
  }));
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

async function searchAutoMatch(context: ToolRequestContext, args: { question: string; limit?: number }): Promise<SearchPayload> {
  const vector = await context.embed.embed(args.question);
  const matched = await matchCategories(context.client, {
    queryVector: vector,
    topN: context.config.matchTopN,
    minSimilarity: context.config.matchMinSimilarity,
  });
  if (matched.length === 0) {
    return { matchedKnowledgeBases: [], chunks: [], message: NO_MATCH_MESSAGE };
  }
  const topK = args.limit ?? context.config.ragTopK;
  // 16.9“时间”行：判断有效的时刻由调用方在一次请求里取一次传给 SQL，SQL 不写 now()。
  const asOf = new Date();
  const chunks = await searchChunksInCategories(context.client, {
    categoryIds: matched.map((item) => item.id),
    queryVector: vector,
    candidateLimit: candidateLimitFor(matched.length, context.config.ragCandidateLimit),
    minSimilarity: context.config.ragMinSimilarity,
    memoMinSimilarity: context.config.ragMemoMinSimilarity,
    memoMax: memoMaxOrNull(context.config.ragMemoMaxInContext),
    asOf,
    asOfDayStart: asOf,
    rangeFrom: null,
    rangeUntil: null,
    topK,
  });
  return { matchedKnowledgeBases: matched, chunks: toToolChunks(chunks), message: null };
}

async function searchInCategories(context: ToolRequestContext, args: { question: string; knowledgeBaseIds: string[]; limit?: number }): Promise<SearchPayload> {
  const missing = await filterExistingCategories(context.client, args.knowledgeBaseIds);
  if (missing.length > 0) {
    throw new ToolError('KB_NOT_FOUND', categoryNotFoundMessage(missing));
  }
  const vector = await context.embed.embed(args.question);
  const topK = args.limit ?? context.config.ragTopK;
  const asOf = new Date();
  const chunks = await searchChunksInCategories(context.client, {
    categoryIds: args.knowledgeBaseIds,
    queryVector: vector,
    candidateLimit: candidateLimitFor(args.knowledgeBaseIds.length, context.config.ragCandidateLimit),
    minSimilarity: context.config.ragMinSimilarity,
    memoMinSimilarity: context.config.ragMemoMinSimilarity,
    memoMax: memoMaxOrNull(context.config.ragMemoMaxInContext),
    asOf,
    asOfDayStart: asOf,
    rangeFrom: null,
    rangeUntil: null,
    topK,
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

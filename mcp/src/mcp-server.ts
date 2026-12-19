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
  LIMIT_INVALID,
  LIMIT_MAX,
  LIMIT_MAX_WITHOUT_TIME,
  LIMIT_WITHOUT_TIME_INVALID,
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
import { DEFAULT_MEMO_TIMEZONE, type McpConfig } from './env';
import type { DbClient } from './db';
import { registerWikiTools } from './wiki';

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

/** docs/06 §7 第 4 条 + 老板交接授权：采用「切片级结果 + 整条备忘元数据」的推荐方案。
 * 普通文档切片不出现这些字段；MEMO 切片补足整条备忘的时间、状态、后继与图片张数。 */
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
  /** 最近修改时间（02·17.3 / D51）；仅 MEMO 切片出现。 */
  updatedAt?: string | null;
  /** 业务生效时间；仅 MEMO 切片出现，可空。 */
  validFrom?: string | null;
  /** 有效期至；仅 MEMO 切片出现，可空。 */
  validUntil?: string | null;
  /** 17.3 四态，按本次请求的 asOf 现算；仅 MEMO 切片出现。 */
  status?: MemoStatus;
  /** 被哪条备忘取代（后继的备忘编号，即文档编号）；仅 MEMO 切片出现。 */
  supersededBy?: string | null;
  /** 图片张数（FR-O2）；仅 MEMO 切片出现，不返回图片本身。 */
  imageCount?: number;
}

/** 17.3 的四种状态，按顺序判，取第一个成立的。 */
export type MemoStatus = 'SUPERSEDED' | 'EXPIRED' | 'NOT_STARTED' | 'VALID';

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
  includeMemos?: boolean;
}

interface SearchInArgs extends TimeArgs {
  question: string;
  knowledgeBaseIds: string[];
  limit?: number;
  includeMemos?: boolean;
}

interface SearchPayload {
  matchedKnowledgeBases?: MatchedCategoryPayload[];
  chunks: ToolChunk[];
  message: string | null;
  /** 18.5/D56：服务器时间（UTC ISO 8601），每请求只取一次。 */
  serverNow: string;
  /** 18.5/D56：固定 "UTC"；输入换算基准见 MCP_MEMO_TIMEZONE，两者不要混。 */
  serverTimezone: string;
  /** 18.5/D56：本次是否并入了预置备忘库（includeMemos=false 或备忘库不在时 false）。 */
  includedMemos: boolean;
}

interface ListPayload {
  knowledgeBases: {
    id: string;
    name: string;
    description: string | null;
    documentCount: number;
    memoCount: number;
  }[];
  count: number;
}

/** 18.5/D56：出参时区固定 UTC（与输入换算基准 MCP_MEMO_TIMEZONE 是两件事）。 */
export const SERVER_TIMEZONE = 'UTC';

/** 17.6.4：配置默认 0 表示不限；SQL 的 :memoMax 传 NULL。 */
function memoMaxOrNull(configured: number): number | null {
  return configured > 0 ? configured : null;
}

/** 17.3 顺序：已被取代 → 已过期 → 未生效 → 有效。判断基准与检索同一条时间轴：
 * 起算型（validFrom）用 asOf；终止型（validUntil、supersededAt）用 asOfDayStart。
 * 取代生效时点在 asOfDayStart 之后不标 SUPERSEDED，日期型的当天有效备忘不误标 EXPIRED。
 * 不另取墙钟，固定 asOf/asOfDayStart 的调用可复验。 */
export function memoStatusOf(
  chunk: Pick<RetrievedChunk, 'memoSupersededBy' | 'memoSupersededAt' | 'memoValidFrom' | 'memoValidUntil'>,
  asOf: Date,
  asOfDayStart: Date,
): MemoStatus {
  if (chunk.memoSupersededBy !== null && chunk.memoSupersededAt !== null
    && Date.parse(chunk.memoSupersededAt) <= asOfDayStart.getTime()) {
    return 'SUPERSEDED';
  }
  if (chunk.memoValidUntil !== null && Date.parse(chunk.memoValidUntil) <= asOfDayStart.getTime()) {
    return 'EXPIRED';
  }
  if (chunk.memoValidFrom !== null && Date.parse(chunk.memoValidFrom) > asOf.getTime()) {
    return 'NOT_STARTED';
  }
  return 'VALID';
}

/** 工具出参：普通文档保持原切片形状；MEMO 切片补整条备忘元数据（125 推荐方案）。 */
function toToolChunks(chunks: readonly RetrievedChunk[], asOf: Date, asOfDayStart: Date): ToolChunk[] {
  return chunks.map((chunk) => {
    const base: ToolChunk = {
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
    };
    if (chunk.sourceType !== 'MEMO') {
      return base;
    }
    return {
      ...base,
      updatedAt: chunk.memoUpdatedAt,
      validFrom: chunk.memoValidFrom,
      validUntil: chunk.memoValidUntil,
      status: memoStatusOf(chunk, asOf, asOfDayStart),
      supersededBy: chunk.memoSupersededBy,
      imageCount: chunk.memoImageCount,
    };
  });
}

const DATE_ONLY = /^\d{4}-\d{2}-\d{2}$/;
// 严格 ISO 时刻：必须带 T、秒和明确的 Z 或 ±HH:mm/±HHmm 偏移；不接受空格、斜杠、无区时刻。
const INSTANT = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.(\d{1,9}))?([zZ]|([+-])(\d{2}):?(\d{2}))$/;
const HAS_TIME_PART = /^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}/;
const HAS_ZONE_SUFFIX = /(?:[zZ]|[+-]\d{2}:?\d{2})$/;

const localDateFormatters = new Map<string, Intl.DateTimeFormat>();

function localDateFormatter(timeZone: string): Intl.DateTimeFormat {
  let formatter = localDateFormatters.get(timeZone);
  if (formatter === undefined) {
    formatter = new Intl.DateTimeFormat('en-US', {
      timeZone,
      calendar: 'gregory',
      numberingSystem: 'latn',
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
    });
    localDateFormatters.set(timeZone, formatter);
  }
  return formatter;
}

/** 某个 UTC 时刻在该时区的自然日（YYYY-MM-DD）。 */
function localDateKey(instantMs: number, timeZone: string): string {
  const parts = localDateFormatter(timeZone).formatToParts(new Date(instantMs));
  const valueOf = (type: string): string => parts.find((part) => part.type === type)?.value ?? '';
  return `${valueOf('year').padStart(4, '0')}-${valueOf('month')}-${valueOf('day')}`;
}

/**
 * 与 Java LocalDate.atStartOfDay(zone) 对齐：返回该时区里目标自然日的第一个有效时刻。
 * 不用“当天固定 offset”回推（夏令时切换日会差一小时）：以 UTC 为轴二分查找
 * 第一个本地日期不早于目标日的时刻；DST 午夜跳变/缺失的 00:00 自然落到切换后的
 * 第一个有效时刻（例如 Australia/Sydney 与 America/Santiago 的代表日）。
 */
function firstInstantOfLocalDate(year: number, month: number, day: number, timeZone: string): Date {
  const target = `${String(year).padStart(4, '0')}-${String(month).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
  // IANA 实际偏移在 -12 到 +14 之间；±30 小时足以让区间两端分别落在目标日前后。
  const utcMidnight = Date.UTC(year, month - 1, day);
  let low = utcMidnight - 30 * 3600 * 1000;
  let high = utcMidnight + 30 * 3600 * 1000;
  if (!(localDateKey(low, timeZone) < target) || !(localDateKey(high, timeZone) >= target)) {
    throw new RangeError(`无法在时区 ${timeZone} 定位自然日 ${target}`);
  }
  while (high - low > 1) {
    const mid = Math.floor((low + high) / 2);
    if (localDateKey(mid, timeZone) >= target) {
      high = mid;
    } else {
      low = mid;
    }
  }
  return new Date(high);
}

function nextCalendarDate(year: number, month: number, day: number): [number, number, number] {
  const next = new Date(Date.UTC(year, month - 1, day + 1));
  return [next.getUTCFullYear(), next.getUTCMonth() + 1, next.getUTCDate()];
}

function isValidCalendarDate(year: number, month: number, day: number): boolean {
  if (month < 1 || month > 12 || day < 1 || day > 31) {
    return false;
  }
  const probe = new Date(Date.UTC(year, month - 1, day));
  return probe.getUTCFullYear() === year && probe.getUTCMonth() === month - 1 && probe.getUTCDate() === day;
}

function invalidTime(name: string, raw: string): ToolError {
  return new ToolError('INVALID_PARAMS',
    `时间参数 ${name} 不合法：${raw}。只接受 YYYY-MM-DD 或带 Z/±HH:mm 偏移的 ISO 时刻`);
}

function missingTimeZone(name: string, raw: string): ToolError {
  return new ToolError('INVALID_PARAMS',
    `时间参数 ${name} 带时刻但没有时区：${raw}。`
    + '请写成带 Z 或 ±HH:mm 的 ISO 时刻，或只写 YYYY-MM-DD（按 MCP_MEMO_TIMEZONE 换算）');
}

/** 严格解析带时区的 ISO 时刻；不使用宿主 Date.parse 的宽松回退。 */
function parseInstant(raw: string, name: string): Date {
  const match = INSTANT.exec(raw);
  if (match === null) {
    if (HAS_TIME_PART.test(raw) && !HAS_ZONE_SUFFIX.test(raw)) {
      throw missingTimeZone(name, raw);
    }
    throw invalidTime(name, raw);
  }
  const [, yearText, monthText, dayText, hourText, minuteText, secondText,
    fractionText, zone, sign, offsetHourText, offsetMinuteText] = match;
  const year = Number(yearText);
  const month = Number(monthText);
  const day = Number(dayText);
  const hour = Number(hourText);
  const minute = Number(minuteText);
  const second = Number(secondText);
  if (!isValidCalendarDate(year, month, day)
    || hour > 23 || minute > 59 || second > 59) {
    throw invalidTime(name, raw);
  }
  const millisecond = fractionText === undefined
    ? 0
    : Number((fractionText + '000').slice(0, 3));
  let utcMs = Date.UTC(year, month - 1, day, hour, minute, second, millisecond);
  if (zone !== 'Z' && zone !== 'z') {
    const offsetHour = Number(offsetHourText);
    const offsetMinute = Number(offsetMinuteText);
    if (offsetHour > 23 || offsetMinute > 59) {
      throw invalidTime(name, raw);
    }
    const offsetMs = (offsetHour * 60 + offsetMinute) * 60_000;
    utcMs -= (sign === '+' ? 1 : -1) * offsetMs;
  }
  const result = new Date(utcMs);
  if (Number.isNaN(result.getTime())) {
    throw invalidTime(name, raw);
  }
  return result;
}

/**
 * 18.3/D52 时间参数解析：YYYY-MM-DD 按 MCP_MEMO_TIMEZONE 换算（作起点取当天 00:00、
 * 作终点取次日 00:00、作时间点取当天 23:59:59，自然日边界与 Java LocalDate.atStartOfDay
 * 一致）；带明确 Z/偏移的 ISO 时刻按原值；带时刻无时区、斜杠写法、无效日期和任何
 * 宿主 Date.parse 才能接受的写法都拒绝，并指明参数名。raw 为空按“未传”处理（返回 null）。
 */
export function parseTimeParam(raw: string | undefined, role: 'point' | 'from' | 'until',
    name: string, timeZone: string = DEFAULT_MEMO_TIMEZONE): Date | null {
  if (raw === undefined || raw === '') {
    return null;
  }
  if (DATE_ONLY.test(raw)) {
    const [year, month, day] = raw.split('-').map(Number);
    if (!isValidCalendarDate(year, month, day)) {
      throw invalidTime(name, raw);
    }
    const dayStart = firstInstantOfLocalDate(year, month, day, timeZone);
    const [nextYear, nextMonth, nextDay] = nextCalendarDate(year, month, day);
    const nextDayStart = firstInstantOfLocalDate(nextYear, nextMonth, nextDay, timeZone);
    if (role === 'until') {
      return nextDayStart;
    }
    if (role === 'point') {
      return new Date(nextDayStart.getTime() - 1000);
    }
    return dayStart;
  }
  return parseInstant(raw, name);
}

const TIME_ARG_KEYS = [
  'asOf', 'timeField', 'recordedFrom', 'recordedUntil',
  'validFrom', 'validUntil', 'occurredFrom', 'occurredUntil',
] as const;

/** 本次调用有没有带时间参数族（决定 limit 上限与候选放大）。 */
export function hasTimeArgs(args: TimeArgs): boolean {
  return TIME_ARG_KEYS.some((key) => args[key] !== undefined);
}

/** docs/06 §2.9：带时间 1-50；不带时间保持原 1-10（旧调用兼容）。 */
export function assertLimitAllowed(args: TimeArgs & { limit?: number }): void {
  const limit = args.limit;
  if (limit === undefined) {
    return;
  }
  if (!Number.isInteger(limit) || limit < 1 || limit > LIMIT_MAX) {
    throw new ToolError('INVALID_PARAMS', LIMIT_INVALID);
  }
  if (!hasTimeArgs(args) && limit > LIMIT_MAX_WITHOUT_TIME) {
    throw new ToolError('INVALID_PARAMS', LIMIT_WITHOUT_TIME_INVALID);
  }
}

export interface ResolveTimeOptions {
  /** 18.3/D52：日期型时间参数的换算基准。 */
  timeZone?: string;
  /** 请求级 now：同一请求的 asOf 默认值与出参 serverNow 用同一个时刻。 */
  now?: Date;
}

export function resolveTime(args: TimeArgs, options: ResolveTimeOptions = {}): {
  asOf: Date;
  asOfDayStart: Date;
  rangeFrom: Date | null;
  rangeUntil: Date | null;
  validRangeFrom: Date | null;
  validRangeUntil: Date | null;
  occurredRangeFrom: Date | null;
  occurredRangeUntil: Date | null;
  historyMode: boolean;
  now: Date;
} {
  const timeZone = options.timeZone ?? DEFAULT_MEMO_TIMEZONE;
  const now = options.now ?? new Date();
  // timeField=unknown 沿用旧行为：不解析 asOf、按当前时刻走（文档描述与实现的差异见交接报告）。
  const explicitAsOf = args.timeField === 'unknown'
    ? null
    : parseTimeParam(args.asOf, 'point', 'asOf', timeZone);
  const asOf = explicitAsOf ?? now;
  const dateOnly = args.asOf !== undefined && DATE_ONLY.test(args.asOf);
  const asOfDayStart = dateOnly
    ? parseTimeParam(args.asOf, 'from', 'asOf', timeZone) ?? asOf
    : asOf;
  const eventMode = args.timeField === 'event';
  if (eventMode) {
    const explicitFrom = parseTimeParam(args.occurredFrom, 'from', 'occurredFrom', timeZone);
    const explicitUntil = parseTimeParam(args.occurredUntil, 'until', 'occurredUntil', timeZone);
    const pointFrom = dateOnly ? asOfDayStart : asOf;
    const pointUntil = dateOnly
      ? parseTimeParam(args.asOf, 'until', 'asOf', timeZone) ?? new Date(asOf.getTime() + 1000)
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
      now,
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
    rangeFrom: parseTimeParam(args.recordedFrom, 'from', 'recordedFrom', timeZone)
      ?? (legacyRecordedFallback ? parseTimeParam(args.validFrom, 'from', 'validFrom', timeZone) : null),
    rangeUntil: parseTimeParam(args.recordedUntil, 'until', 'recordedUntil', timeZone)
      ?? (legacyRecordedFallback ? parseTimeParam(args.validUntil, 'until', 'validUntil', timeZone) : null),
    validRangeFrom: validMode
      ? parseTimeParam(args.validFrom, 'from', 'validFrom', timeZone) : null,
    validRangeUntil: validMode
      ? parseTimeParam(args.validUntil, 'until', 'validUntil', timeZone) : null,
    occurredRangeFrom: null,
    occurredRangeUntil: null,
    historyMode: false,
    now,
  };
}

/** 18.4：预置备忘库并进查询集合；已在集合里的不重复加，备忘库不存在时不并入。 */
export function withMemoCategory(base: readonly string[], memoCategoryId: string | null | undefined,
    includeMemos: boolean, memoExists: boolean): string[] {
  const ids = new Set(base);
  if (includeMemos && memoExists && memoCategoryId) {
    ids.add(memoCategoryId);
  }
  return [...ids];
}

/** 18.4：includeMemos=false 或备忘库不在时 false。 */
function includedMemosFor(includeMemos: boolean, memoExists: boolean): boolean {
  return includeMemos && memoExists;
}

async function categoryExists(context: ToolRequestContext, categoryId: string): Promise<boolean> {
  if (!categoryId) {
    return false;
  }
  const missing = await filterExistingCategories(context.client, [categoryId]);
  return missing.length === 0;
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
  if (context.config.wikiEnabled) {
    registerWikiTools(server, {
      client: context.client, embed: context.embed, embeddingModel: context.config.embeddingModel,
    }, (name, question, work) => runTool(context, name, question, work),
    (args, embed) => searchInCategories({ ...context, embed }, args));
  }
  return server;
}

export async function searchAutoMatch(context: ToolRequestContext, args: SearchArgs): Promise<SearchPayload> {
  assertLimitAllowed(args);
  const now = new Date();
  const time = resolveTime(args, { timeZone: context.config.memoTimezone, now });
  const topK = args.limit ?? context.config.ragTopK;
  const includeMemos = args.includeMemos ?? true;
  const vector = await context.embed.embed(args.question);
  const matchedAll = await matchCategories(context.client, {
    queryVector: vector,
    topN: context.config.matchTopN,
    minSimilarity: context.config.matchMinSimilarity,
    embeddingModel: context.config.embeddingModel,
  });
  // 18.4：自动匹配的 matchedKnowledgeBases 是描述匹配的输出，备忘库不经描述匹配、
  // 直接并入查询集合（不编造相似度）。includeMemos=false 时保持原行为（含描述匹配）。
  const matched = includeMemos
    ? matchedAll.filter((item) => item.id !== context.config.memoCategoryId)
    : matchedAll;
  const memoExists = includeMemos ? await categoryExists(context, context.config.memoCategoryId) : false;
  const categoryIds = withMemoCategory(matched.map((item) => item.id),
    context.config.memoCategoryId, includeMemos, memoExists);
  const response = {
    serverNow: now.toISOString(),
    serverTimezone: SERVER_TIMEZONE,
    includedMemos: includedMemosFor(includeMemos, memoExists),
  };
  if (categoryIds.length === 0) {
    return { matchedKnowledgeBases: [], chunks: [], message: NO_MATCH_MESSAGE, ...response };
  }
  const chunks = await searchChunksInCategories(context.client, {
    categoryIds,
    queryVector: vector,
    candidateLimit: candidateLimitFor(categoryIds.length, context.config.ragCandidateLimit, topK),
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
  const message = matched.length === 0 && chunks.length === 0 ? NO_MATCH_MESSAGE : null;
  return { matchedKnowledgeBases: matched, chunks: toToolChunks(chunks, time.asOf, time.asOfDayStart), message, ...response };
}

export async function searchInCategories(context: ToolRequestContext, args: SearchInArgs): Promise<SearchPayload> {
  assertLimitAllowed(args);
  const now = new Date();
  const time = resolveTime(args, { timeZone: context.config.memoTimezone, now });
  const topK = args.limit ?? context.config.ragTopK;
  const includeMemos = args.includeMemos ?? true;
  const missing = await filterExistingCategories(context.client, args.knowledgeBaseIds);
  if (missing.length > 0) {
    throw new ToolError('KB_NOT_FOUND', categoryNotFoundMessage(missing));
  }
  // 调用方已显式给出备忘库时不重复加，也不再查一次存在性（上面已校验过）。
  const memoExists = includeMemos
    && (args.knowledgeBaseIds.includes(context.config.memoCategoryId)
      || await categoryExists(context, context.config.memoCategoryId));
  const categoryIds = withMemoCategory(args.knowledgeBaseIds,
    context.config.memoCategoryId, includeMemos, memoExists);
  const vector = await context.embed.embed(args.question);
  const chunks = await searchChunksInCategories(context.client, {
    categoryIds,
    queryVector: vector,
    candidateLimit: candidateLimitFor(categoryIds.length, context.config.ragCandidateLimit, topK),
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
  return {
    chunks: toToolChunks(chunks, time.asOf, time.asOfDayStart),
    message: null,
    serverNow: now.toISOString(),
    serverTimezone: SERVER_TIMEZONE,
    includedMemos: includedMemosFor(includeMemos, memoExists),
  };
}

export async function listAll(context: ToolRequestContext): Promise<ListPayload> {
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

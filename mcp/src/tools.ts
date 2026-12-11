// 三个工具（02·16.4）：名称、描述、入参、出参与错误文案照表。
// 描述写给 AI：做什么、什么时候用、失败时怎么办、与其他工具怎么配合。
import { z } from 'zod';

export const TOOL_SEARCH = 'search_knowledge_base';
export const TOOL_SEARCH_IN = 'search_knowledge_base_in';
export const TOOL_LIST = 'list_knowledge_bases';

export const TOOL_NAMES = [TOOL_SEARCH, TOOL_SEARCH_IN, TOOL_LIST] as const;

/** docs/06 §2.9（裁决九）：带时间查一次最多 50 条；不带时间仍保持原 1-10（18.8 兼容回归）。 */
export const LIMIT_MAX = 50;
export const LIMIT_MAX_WITHOUT_TIME = 10;
export const KB_IDS_MAX = 10;

const QUESTION_DESC = '用户的原始问题，直接传原话不要改写（1-4000 字符）';
const LIMIT_DESC = '返回的片段条数上限（1-50；不传时间参数时最多 10，带时间参数时最多 50；默认 5）';
const KB_IDS_DESC = '目标知识库的 id 列表（UUID，1-10 个；可先调用 list_knowledge_bases 获取）';
const INCLUDE_MEMOS_DESC =
  '是否把预置的“备忘”知识库一起检索（默认 true）。只查文档时传 false；'
  + '备忘库不存在时该参数不起作用，工具照常工作。';

export const QUESTION_INVALID = 'question 参数非法：必填，长度须为 1-4000 字符';
export const LIMIT_INVALID = 'limit 参数非法：须为 1-50 的整数';
export const LIMIT_WITHOUT_TIME_INVALID =
  'limit 参数非法：不带时间参数时最多 10 条；带时间参数'
  + '（asOf/timeField/recorded*/valid*/occurred*）时最多 50 条';

/** docs/05 §2.5 + 18.3/D52：可选时间参数；不传时按原来的「当前」语义。 */
const TIME_DESC = '可选时间参数：YYYY-MM-DD（按 MCP_MEMO_TIMEZONE 换算，默认北京时间）'
  + '或带时区的 ISO 时刻；带时刻但没有时区的写法会被拒绝。';
const timeFields = {
  asOf: z.string().optional().describe('时间点：看那一刻有效/记下的内容。' + TIME_DESC),
  timeField: z.enum(['recorded', 'valid', 'event', 'unknown']).optional()
    .describe('时间口径：recorded=记录时间，valid=业务有效时间，event=事情发生时间，unknown=不筛。'),
  recordedFrom: z.string().optional().describe('记录时间范围起点（含）。' + TIME_DESC),
  recordedUntil: z.string().optional().describe('记录时间范围终点（不含）。' + TIME_DESC),
  validFrom: z.string().optional().describe('业务有效时间范围起点（含）。' + TIME_DESC),
  validUntil: z.string().optional().describe('业务有效时间范围终点（不含）。' + TIME_DESC),
  occurredFrom: z.string().optional().describe('事件发生时间范围起点（含）。' + TIME_DESC),
  occurredUntil: z.string().optional().describe('事件发生时间范围终点（不含）。' + TIME_DESC),
};

export const searchSchema = {
  question: z.string().min(1, QUESTION_INVALID).max(4000, QUESTION_INVALID)
    .describe(QUESTION_DESC),
  limit: z.number().int(LIMIT_INVALID).min(1, LIMIT_INVALID).max(LIMIT_MAX, LIMIT_INVALID)
    .optional()
    .describe(LIMIT_DESC),
  includeMemos: z.boolean().optional().describe(INCLUDE_MEMOS_DESC),
  ...timeFields,
};

export const searchInSchema = {
  question: z.string().min(1, QUESTION_INVALID).max(4000, QUESTION_INVALID)
    .describe(QUESTION_DESC),
  knowledgeBaseIds: z.array(z.string().uuid('knowledgeBaseIds 参数非法：每项须为 UUID'))
    .min(1, 'knowledgeBaseIds 参数非法：至少 1 个，至多 10 个')
    .max(KB_IDS_MAX, 'knowledgeBaseIds 参数非法：至少 1 个，至多 10 个')
    .describe(KB_IDS_DESC),
  limit: z.number().int(LIMIT_INVALID).min(1, LIMIT_INVALID).max(LIMIT_MAX, LIMIT_INVALID)
    .optional()
    .describe(LIMIT_DESC),
  includeMemos: z.boolean().optional().describe(INCLUDE_MEMOS_DESC),
  ...timeFields,
};

export const listSchema = {};

export const SEARCH_DESCRIPTION =
  '在个人知识库中检索文档片段。输入用户的原始问题，系统先按语义相似度自动匹配最相关的'
  + '知识库（默认取描述向量最相似的前 3 个，数量可配置），再在匹配到的库里统一排序检索'
  + '文档片段，返回片段列表（默认 5 条，可用 limit 调整）。默认同时检索预置的“备忘”'
  + '知识库（includeMemos=false 可关）；每条结果带 sourceType 与 recordedAt，响应带'
  + ' serverNow/serverTimezone/includedMemos。适合不知道有哪些知识库、或不确定该用哪个库'
  + '的场景。未匹配到知识库时返回里会明确说明，并建议先调用 list_knowledge_bases。';

export const SEARCH_IN_DESCRIPTION =
  '在指定的知识库（支持多个 id）中检索文档片段，跳过自动匹配。适合已经知道目标知识库 id '
  + '的场景（可先调用 list_knowledge_bases 获取 id）。默认同时检索预置的“备忘”知识库'
  + '（includeMemos=false 可关）。id 不存在时返回明确说明哪些 id 不存在。';

export const LIST_DESCRIPTION =
  '查询个人知识库的完整清单，返回每个知识库的 id、名称、描述、文档数与备忘数。文档数不含'
  + '备忘，备忘单独计数（备忘库的文档数为 0）。适合调用方不确定该用哪个库时先看清单再决定；'
  + '也是自动匹配未命中时的兜底。没有知识库时返回空数组。';

// 检索一致性实现（02·16.9 约定表 + 17.6.2 检索谓词 + 16.4 出参）：物化 CTE、ANY 多库过滤、
// 内层备忘有效性四条件与时间范围、外层按来源类型分阈值与备忘限额（scope 并入同一条 SQL）、
// 排序“相似度降序、记录时间降序、切片 id 升序”、跨库去重（保相似度最高）、rank 从 1 开始。
// 与 Java 侧 JdbcChunkRepository.search + ChatRetrievalService.dedup/rank 逐条对应。
import { withRetrievalTransaction, type DbClient } from './db';
import { SQL_FAILED_MESSAGE, ToolError } from './errors';

export interface RetrievedChunk {
  rank: number;
  similarity: number;
  knowledgeBaseId: string;
  knowledgeBaseName: string;
  documentId: string;
  documentTitle: string;
  headingPath: string;
  content: string;
  /** 来源类型（17.6.2）：工具出参不带（归里程碑五），契约快照带。 */
  sourceType: string;
  /** 记录时间 = 文档入库时间 d.created_at（ISO 世界时字符串或 null）。 */
  recordedAt: string | null;
  /** docs/05 §3：去重身份保留文档版本与备忘有效区间；非备忘为空。 */
  documentVersion: number;
  memoValidFrom: string | null;
  memoValidUntil: string | null;
  /** docs/05 §8：事件发生时间；老数据为空表示未知。 */
  occurredAt: string | null;
  /** 125 采用“切片 + 整条备忘元数据”：最近修改时间（kb_memo.updated_at）。 */
  memoUpdatedAt: string | null;
  /** 被哪条备忘取代；值为后继备忘的文档编号（即 memoId），未取代为空。 */
  memoSupersededBy: string | null;
  /** 取代生效时间（kb_memo.superseded_at）；状态按它与查询时间轴比较。 */
  memoSupersededAt: string | null;
  /** 这条备忘的图片张数（FR-O2）；非备忘为 0。 */
  memoImageCount: number;
  /** 查询级标志：选中的知识库里有没有文档（决定备忘配额是否生效）。 */
  hasDocuments: boolean;
  /** docs/05 §3：同一查询口径下的可见事实，去重身份与出参都用它。 */
  facts: MemoFactRow[];
}

export interface MatchedCategory {
  id: string;
  name: string;
  similarity: number;
}

export interface KnowledgeBaseSummary {
  id: string;
  name: string;
  description: string | null;
  /** FR-O4：只数来源类型不是 MEMO 的文档行。 */
  documentCount: number;
  /** FR-O4：来源类型是 MEMO 的行数，与主应用 17.10 的口径一致。 */
  memoCount: number;
}

/** 16.9 候选放大：min(RAG_CANDIDATE_LIMIT × 库数, 50)。 */
export const CANDIDATE_CAP = 50;

/**
 * 16.9 候选放大。docs/06 §2.9：带时间查一次最多 50 条，候选也要同步放大，
 * 否则 limit=50 时内层只取 configuredLimit × 库数（默认 10）个候选，凑不满 50 条。
 * topK 省略（0）时保持原公式，旧调用不变。
 */
export function candidateLimitFor(categoryCount: number, configuredLimit: number, topK = 0): number {
  if (categoryCount < 1) {
    throw new ToolError('INVALID_PARAMS', '知识库数量至少为 1');
  }
  return Math.min(Math.max(configuredLimit * categoryCount, topK), CANDIDATE_CAP);
}

const SIMILARITY_DECIMALS = 6;

/** 快照口径：相似度四舍五入到 6 位小数（Java 侧同口径，16.9 快照对比）。 */
export function roundSimilarity(value: number): number {
  return Number(value.toFixed(SIMILARITY_DECIMALS));
}

// 17.6.2 检索谓词。参数：$1 查询向量、$2 库 id 数组、$3 候选数、$4 文档阈值、
// $5 备忘阈值、$6 :asOf（起算型时刻与它比较）、$7 记录范围起点、$8 记录范围终点（不含）、
// $9 :asOfDayStart（终止型时刻与它比较：时间点只给日期时是那天 00:00:00 北京时间，
// 带时刻或不给时间点时等于 $6；16.9 约定表新增行）、$10 向量模型、$11/$12 业务有效范围起止、
// $13 历史口径开关、$14/$15 事件时间范围起止（docs/05 §8，与业务有效区间分开）。
// docs/05 §3：SQL 不再做最终 topK / 备忘配额截断——先返回候选，去重后再在调用侧消耗配额、取 topK。
const CHUNK_SEARCH_SQL = `
WITH nearest AS MATERIALIZED (
    SELECT k.id, k.document_id, k.category_id, k.heading_path,
           k.content, COALESCE(d.published_title, d.title) AS document_title,
           c.name AS category_name,
           d.source_type, d.created_at AS recorded_at,
           COALESCE(d.published_version, d.version) AS document_version,
           CASE WHEN d.published_version IS NOT NULL
                THEN d.published_memo_valid_from ELSE m.valid_from END AS memo_valid_from,
           CASE WHEN d.published_version IS NOT NULL
                THEN d.published_memo_valid_until ELSE m.valid_until END AS memo_valid_until,
           CASE WHEN d.published_version IS NOT NULL
                THEN d.published_memo_occurred_at ELSE m.occurred_at END AS memo_occurred_at,
           m.updated_at AS memo_updated_at,
           m.superseded_by AS memo_superseded_by,
           m.superseded_at AS memo_superseded_at,
           (SELECT COUNT(*) FROM kb_memo_image i WHERE i.document_id = d.id) AS memo_image_count,
           1 - (k.embedding <=> CAST($1 AS vector)) AS similarity
    FROM kb_chunk k
    JOIN kb_document d ON d.id = k.document_id AND d.category_id = k.category_id AND d.alias_of IS NULL
    JOIN kb_category c ON c.id = k.category_id
    LEFT JOIN kb_memo m ON m.document_id = d.id
    WHERE k.category_id = ANY(CAST($2 AS uuid[]))
      AND (CAST($10 AS text) IS NULL OR k.embedding_model = CAST($10 AS text))
      -- docs/05 §2.3 评审批次：只服务已发布代号对应的切片；编辑/重向量化中的草稿切片切换前不可见。
      AND k.ingest_revision = d.published_ingest_revision
      AND (
        (
          (CAST($14 AS timestamptz) IS NOT NULL OR CAST($15 AS timestamptz) IS NOT NULL)
          -- 事件查询只对备忘成立：普通文档没有事件时间，不能靠 OR 分支绕过过滤，
          -- 也不能先占掉候选名额（未知事件时间不占事件候选配额）。
          AND d.source_type = 'MEMO'
          AND (CASE WHEN d.published_version IS NOT NULL
                    THEN d.published_memo_occurred_at ELSE m.occurred_at END) IS NOT NULL
          AND (CAST($15 AS timestamptz) IS NULL
               OR (CASE WHEN d.published_version IS NOT NULL
                        THEN d.published_memo_occurred_at ELSE m.occurred_at END)
                  < CAST($15 AS timestamptz))
          AND (CAST($14 AS timestamptz) IS NULL
               OR (CASE WHEN d.published_version IS NOT NULL
                        THEN d.published_memo_occurred_at ELSE m.occurred_at END)
                  >= CAST($14 AS timestamptz))
          AND m.superseded_by IS NULL
        )
        OR
        (
          (CAST($14 AS timestamptz) IS NULL AND CAST($15 AS timestamptz) IS NULL)
          AND (d.source_type <> 'MEMO' OR (
                (
                ((CAST($11 AS timestamptz) IS NOT NULL OR CAST($12 AS timestamptz) IS NOT NULL)
                 AND (CAST($12 AS timestamptz) IS NULL
                      OR (CASE WHEN d.published_version IS NOT NULL
                               THEN d.published_memo_valid_from ELSE m.valid_from END) IS NULL
                      OR (CASE WHEN d.published_version IS NOT NULL
                               THEN d.published_memo_valid_from ELSE m.valid_from END)
                         < CAST($12 AS timestamptz))
                 AND (CAST($11 AS timestamptz) IS NULL
                      OR (CASE WHEN d.published_version IS NOT NULL
                               THEN d.published_memo_valid_until ELSE m.valid_until END) IS NULL
                      OR (CASE WHEN d.published_version IS NOT NULL
                               THEN d.published_memo_valid_until ELSE m.valid_until END)
                         > CAST($11 AS timestamptz))
                 -- 只有范围终点（起点为空）时不能写成 superseded_at > NULL：
                 -- 开放起点应包含“当时有效、后来被取代”的记录。
                 AND (CAST($11 AS timestamptz) IS NULL
                      OR m.superseded_by IS NULL
                      OR m.superseded_at > CAST($11 AS timestamptz)))
                OR
                ((CAST($11 AS timestamptz) IS NULL AND CAST($12 AS timestamptz) IS NULL)
                 AND (CAST($13 AS boolean) IS TRUE OR d.created_at <= CAST($6 AS timestamptz))
                 AND ((CASE WHEN d.published_version IS NOT NULL
                            THEN d.published_memo_valid_from ELSE m.valid_from END) IS NULL
                      OR (CASE WHEN d.published_version IS NOT NULL
                               THEN d.published_memo_valid_from ELSE m.valid_from END)
                         <= CAST($6 AS timestamptz))
                 AND ((CASE WHEN d.published_version IS NOT NULL
                            THEN d.published_memo_valid_until ELSE m.valid_until END) IS NULL
                      OR (CASE WHEN d.published_version IS NOT NULL
                               THEN d.published_memo_valid_until ELSE m.valid_until END)
                         > CAST($9 AS timestamptz))
                 AND (m.superseded_by IS NULL OR m.superseded_at > CAST($9 AS timestamptz)))
            )))
        )
      )
      AND (CAST($7 AS timestamptz) IS NULL OR d.created_at >= CAST($7 AS timestamptz))
      AND (CAST($8 AS timestamptz) IS NULL OR d.created_at <  CAST($8 AS timestamptz))
    ORDER BY k.embedding <=> CAST($1 AS vector)
    LIMIT $3
),
scope AS MATERIALIZED (
    SELECT EXISTS (
        SELECT 1 FROM kb_document d
        WHERE d.category_id = ANY(CAST($2 AS uuid[])) AND d.alias_of IS NULL
          AND d.source_type <> 'MEMO') AS has_documents
),
kept AS MATERIALIZED (
    SELECT n.*
    FROM nearest n
    WHERE (n.source_type <> 'MEMO' AND n.similarity >= $4)
       OR (n.source_type = 'MEMO' AND n.similarity >= $5)
)
SELECT kept.id, kept.document_id, kept.category_id, kept.heading_path, kept.content,
       kept.document_title, kept.category_name, kept.source_type, kept.recorded_at, kept.similarity,
       kept.document_version, kept.memo_valid_from, kept.memo_valid_until, kept.memo_occurred_at,
       kept.memo_updated_at, kept.memo_superseded_by, kept.memo_superseded_at, kept.memo_image_count,
       (SELECT has_documents FROM scope) AS has_documents
FROM kept
ORDER BY similarity DESC, recorded_at DESC, id ASC`;

const MATCH_SQL = `
WITH nearest AS MATERIALIZED (
    SELECT c.id, c.name,
           1 - (e.embedding <=> CAST($1 AS vector)) AS similarity
    FROM kb_category_embedding e
    JOIN kb_category c ON c.id = e.category_id
    WHERE (CAST($4 AS text) IS NULL OR e.embedding_model = CAST($4 AS text))
    ORDER BY e.embedding <=> CAST($1 AS vector)
    LIMIT $2
)
SELECT * FROM nearest
WHERE similarity >= $3
ORDER BY similarity DESC, id ASC`;

const LIST_SQL = `
SELECT c.id, c.name, c.description,
       (SELECT COUNT(*) FROM kb_document d WHERE d.category_id = c.id AND d.alias_of IS NULL
            AND d.source_type <> 'MEMO') AS document_count,
       (SELECT COUNT(*) FROM kb_document d WHERE d.category_id = c.id AND d.alias_of IS NULL
            AND d.source_type = 'MEMO') AS memo_count
FROM kb_category c
ORDER BY c.created_at ASC, c.id ASC`;

const EXISTS_SQL = 'SELECT id FROM kb_category WHERE id = ANY(CAST($1 AS uuid[]))';

export interface SearchParams {
  categoryIds: readonly string[];
  queryVector: readonly number[];
  candidateLimit: number;
  minSimilarity: number;
  /** 备忘切片单独的阈值（17.6.2 外层按来源类型各用各的）。 */
  memoMinSimilarity: number;
  /** 备忘限额 N；null = 不限（17.6.4）。 */
  memoMax: number | null;
  /** 判断有效的时刻（16.9“时间”行）：调用方取一次传入，SQL 不写 now()。 */
  asOf: Date;
  /**
   * 终止型时刻的比较基准（16.9 新增行）：valid_until / superseded_at 与它比较。
   * 时间点只给日期时传那天 00:00:00 北京时间；带时刻或不给时间点时传 asOf（等于省略）。
   */
  asOfDayStart?: Date | null;
  /** 时间范围（17.6.2）；没有范围传 null。左闭右开。 */
  rangeFrom: Date | null;
  rangeUntil: Date | null;
  topK: number;
  /** docs/05 §2.6：只召回同一向量模型写入的候选；null 表示不隔离（契约夹具用）。 */
  embeddingModel?: string | null;
  /** docs/05 §2.5：业务有效区间求交参数（历史口径）；null 表示不按有效区间筛。 */
  validRangeFrom?: Date | null;
  validRangeUntil?: Date | null;
  /** true 时历史口径不再额外套「当前有效」的记录时间条件。 */
  historyMode?: boolean;
  /** docs/05 §8：事件时间范围（左闭右开），与业务有效区间分开；null 表示不按事件时间筛。 */
  occurredFrom?: Date | null;
  occurredUntil?: Date | null;
}

/** 多库向量检索：事务内 SET LOCAL + 物化 CTE，输出已按 16.9 排序。
 * docs/05 §3：SQL 只返回候选；先挂可见事实、按「内容 + 事实/版本/区间」去重，再取 topK。 */
export async function searchChunksInCategories(client: DbClient, params: SearchParams): Promise<RetrievedChunk[]> {
  try {
    return await withRetrievalTransaction(client, async () => {
      const vectorText = toVectorLiteral(params.queryVector);
      const asOfDayStart = params.asOfDayStart ?? params.asOf;
      const rows = await client.query<ChunkRow>(CHUNK_SEARCH_SQL, [
        vectorText,
        params.categoryIds,
        params.candidateLimit,
        params.minSimilarity,
        params.memoMinSimilarity,
        params.asOf,
        params.rangeFrom,
        params.rangeUntil,
        asOfDayStart,
        params.embeddingModel ?? null,
        params.validRangeFrom ?? null,
        params.validRangeUntil ?? null,
        params.historyMode ?? false,
        params.occurredFrom ?? null,
        params.occurredUntil ?? null,
      ]);
      const mapped = rows.map(mapChunkRow);
      const memoDocumentIds = [...new Set(mapped
        .filter((row) => row.sourceType === 'MEMO')
        .map((row) => row.documentId))];
      const facts = memoDocumentIds.length === 0
        ? []
        : await findMemoFacts(client, {
          documentIds: memoDocumentIds,
          asOf: params.asOf,
          validFrom: params.validRangeFrom ?? null,
          validUntil: params.validRangeUntil ?? null,
        });
      const factsByDocument = new Map<string, MemoFactRow[]>();
      for (const fact of facts) {
        const list = factsByDocument.get(fact.documentId) ?? [];
        list.push(fact);
        factsByDocument.set(fact.documentId, list);
      }
      return dedupAndRank(mapped.map((row) => ({
        ...row,
        facts: factsByDocument.get(row.documentId) ?? [],
      })), params.topK, params.memoMax, rows[0]?.has_documents ?? false);
    });
  } catch (error: unknown) {
    if (error instanceof ToolError) {
      throw error;
    }
    throw new ToolError('SQL_FAILED', SQL_FAILED_MESSAGE);
  }
}

interface ChunkRow {
  id: string;
  document_id: string;
  category_id: string;
  heading_path: string | null;
  content: string;
  document_title: string;
  category_name: string;
  source_type: string;
  recorded_at: Date | null;
  similarity: number;
  document_version: number;
  memo_valid_from: Date | null;
  memo_valid_until: Date | null;
  memo_occurred_at: Date | null;
  memo_updated_at: Date | null;
  memo_superseded_by: string | null;
  memo_superseded_at: Date | null;
  memo_image_count: string | number;
  has_documents: boolean;
}

function mapChunkRow(row: ChunkRow): RetrievedChunk {
  return {
    rank: 0,
    similarity: roundSimilarity(Number(row.similarity)),
    knowledgeBaseId: String(row.category_id),
    knowledgeBaseName: String(row.category_name),
    documentId: String(row.document_id),
    documentTitle: String(row.document_title),
    headingPath: row.heading_path === null ? '' : String(row.heading_path),
    content: String(row.content),
    sourceType: String(row.source_type),
    recordedAt: row.recorded_at === null ? null : row.recorded_at.toISOString(),
    documentVersion: Number(row.document_version ?? 0),
    memoValidFrom: row.memo_valid_from === null ? null : new Date(row.memo_valid_from).toISOString(),
    memoValidUntil: row.memo_valid_until === null ? null : new Date(row.memo_valid_until).toISOString(),
    occurredAt: row.memo_occurred_at === null ? null : new Date(row.memo_occurred_at).toISOString(),
    memoUpdatedAt: row.memo_updated_at === null ? null : new Date(row.memo_updated_at).toISOString(),
    memoSupersededBy: row.memo_superseded_by === null ? null : String(row.memo_superseded_by),
    memoSupersededAt: row.memo_superseded_at === null ? null : new Date(row.memo_superseded_at).toISOString(),
    memoImageCount: Number(row.memo_image_count ?? 0),
    hasDocuments: Boolean(row.has_documents),
    facts: [],
  };
}

/**
 * docs/05 §3 去重身份：普通文档按内容（16.9 原口径）；备忘额外带文档版本、业务有效区间
 * 与可见事实 id，同一段文案代表不同事实/版本/区间时不会被抹掉。
 */
export function dedupKey(row: RetrievedChunk): string {
  if (row.sourceType !== 'MEMO') {
    return row.content;
  }
  const factIds = row.facts.map((fact) => fact.factId).sort().join(',');
  return `${row.content}|v${row.documentVersion}|f${row.memoValidFrom ?? ''}`
    + `|u${row.memoValidUntil ?? ''}|o${row.occurredAt ?? ''}|facts:${factIds}`;
}

/**
 * 16.9 去重（17.6.5）：按去重身份只留输入顺序里的第一条；topK 为空时不截断。
 * docs/05 §3/§8：调用方在最终 topK 之前调用它；备忘配额在去重之后计数，
 * 重复条目不再占用配额名额。
 */
export function dedupAndRank(rows: readonly RetrievedChunk[], topK?: number,
    memoMax?: number | null, hasDocuments = false): RetrievedChunk[] {
  const seen = new Set<string>();
  const result: RetrievedChunk[] = [];
  const quotaEnabled = hasDocuments && memoMax !== null && memoMax !== undefined && memoMax > 0;
  let memos = 0;
  for (const row of rows) {
    const key = dedupKey(row);
    if (seen.has(key)) {
      continue;
    }
    seen.add(key);
    if (quotaEnabled && row.sourceType === 'MEMO') {
      if (memos >= memoMax) {
        continue;
      }
      memos += 1;
    }
    result.push({ ...row, rank: result.length + 1 });
    if (topK !== undefined && result.length >= topK) {
      break;
    }
  }
  return result;
}

export interface MatchParams {
  queryVector: readonly number[];
  topN: number;
  minSimilarity: number;
  /** docs/05 §2.6：描述向量也按模型隔离；null/省略时不隔离。 */
  embeddingModel?: string | null;
}

/** 自动匹配（16.4 工具一）：描述向量最相似的 topN 个库，阈值外滤，不过线一个都不留。 */
export async function matchCategories(client: DbClient, params: MatchParams): Promise<MatchedCategory[]> {
  try {
    return await withRetrievalTransaction(client, async () => {
      const rows = await client.query<MatchRow>(MATCH_SQL, [
        toVectorLiteral(params.queryVector),
        params.topN,
        params.minSimilarity,
        params.embeddingModel ?? null,
      ]);
      return rows.map((row) => ({
        id: String(row.id),
        name: String(row.name),
        similarity: roundSimilarity(Number(row.similarity)),
      }));
    });
  } catch (error: unknown) {
    if (error instanceof ToolError) {
      throw error;
    }
    throw new ToolError('SQL_FAILED', SQL_FAILED_MESSAGE);
  }
}

interface MatchRow {
  id: string;
  name: string;
  similarity: number;
}

export async function listKnowledgeBases(client: DbClient): Promise<KnowledgeBaseSummary[]> {
  try {
    const rows = await client.query<ListRow>(LIST_SQL, []);
    return rows.map((row) => ({
      id: String(row.id),
      name: String(row.name),
      description: row.description === null ? null : String(row.description),
      documentCount: Number(row.document_count),
      memoCount: Number(row.memo_count),
    }));
  } catch {
    throw new ToolError('SQL_FAILED', SQL_FAILED_MESSAGE);
  }
}

interface ListRow {
  id: string;
  name: string;
  description: string | null;
  document_count: string;
  memo_count: string;
}

/** 存在性校验（16.4 工具二）：一次 SQL 查出存在的 id，差集即不存在的清单。 */
export async function filterExistingCategories(client: DbClient, ids: readonly string[]): Promise<string[]> {
  try {
    const rows = await client.query<ExistsRow>(EXISTS_SQL, [ids]);
    const existing = new Set(rows.map((row) => String(row.id)));
    return ids.filter((id) => !existing.has(id));
  } catch {
    throw new ToolError('SQL_FAILED', SQL_FAILED_MESSAGE);
  }
}

interface ExistsRow {
  id: string;
}

/** docs/05 §2.4：检索结果附带的可见事实（已确认、按查询口径筛过）。 */
export interface MemoFactRow {
  factId: string;
  documentId: string;
  subjectKey: string;
  attributeKey: string;
  valueType: string;
  valueText: string;
  validFrom: string;
  validUntil: string | null;
  recordedAt: string;
  sourceRevision: number;
  evidenceStart: number;
  evidenceEnd: number | null;
  evidenceText: string | null;
}

const FACTS_SQL = `
WITH base AS (
  SELECT f.id, f.document_id, f.subject_key, f.attribute_key, f.value_type, f.value_text,
         f.valid_from, f.recorded_at, f.source_revision,
         f.evidence_start, f.evidence_end, f.evidence_text,
         COALESCE(d.published_version, d.version) AS own_published_version,
         CASE
             WHEN deleted.fact_id IS NOT NULL THEN deleted.replacement_effective
             WHEN nf.id IS NULL THEN TRUE
             WHEN nd.published_version IS NOT NULL
                  AND nf.source_revision <= nd.published_version THEN TRUE
             ELSE FALSE
         END AS successor_effective,
         CASE
             WHEN deleted.replacement_effective THEN f.valid_until
             WHEN nf.id IS NULL AND deleted.fact_id IS NULL THEN f.valid_until
             WHEN nd.published_version IS NOT NULL
                  AND nf.source_revision <= nd.published_version THEN f.valid_until
             WHEN close_rev.fact_id IS NOT NULL THEN close_rev.previous_valid_until
             ELSE f.valid_until
         END AS effective_valid_until
  FROM kb_memo_fact f
  JOIN kb_document d ON d.id = f.document_id
  LEFT JOIN kb_memo_fact nf ON nf.id = f.superseded_by
  LEFT JOIN kb_document nd ON nd.id = nf.document_id
  LEFT JOIN kb_deleted_memo_fact deleted ON deleted.fact_id = f.superseded_by
  LEFT JOIN LATERAL (
      SELECT rv.fact_id, rv.previous_valid_until
      FROM kb_memo_fact_revision rv
      WHERE rv.fact_id = f.id AND rv.action = 'CLOSE'
        AND rv.new_superseded_by = f.superseded_by
      ORDER BY rv.revision_no DESC
      LIMIT 1
  ) close_rev ON TRUE
  WHERE f.status = 'CONFIRMED'
)
SELECT id, document_id, subject_key, attribute_key, value_type, value_text,
       valid_from, effective_valid_until AS valid_until, recorded_at, source_revision,
       evidence_start, evidence_end, evidence_text
FROM base
WHERE document_id = ANY(CAST($1 AS uuid[]))
  AND source_revision <= own_published_version
  AND (
      (CAST($2 AS timestamptz) IS NOT NULL OR CAST($3 AS timestamptz) IS NOT NULL)
      AND (CAST($3 AS timestamptz) IS NULL OR valid_from < CAST($3 AS timestamptz))
      AND (CAST($2 AS timestamptz) IS NULL OR effective_valid_until IS NULL
           OR effective_valid_until > CAST($2 AS timestamptz))
    OR
      (CAST($2 AS timestamptz) IS NULL AND CAST($3 AS timestamptz) IS NULL
       AND valid_from <= CAST($4 AS timestamptz)
       AND (effective_valid_until IS NULL OR effective_valid_until > CAST($4 AS timestamptz)))
  )
ORDER BY document_id ASC, valid_from DESC, recorded_at DESC`;

/** docs/05 §2.5：历史范围按有效区间求交；没有范围时取某一时刻可见的事实。 */
export async function findMemoFacts(client: DbClient, params: {
  documentIds: readonly string[];
  asOf: Date;
  validFrom?: Date | null;
  validUntil?: Date | null;
}): Promise<MemoFactRow[]> {
  if (params.documentIds.length === 0) {
    return [];
  }
  try {
    const rows = await client.query<Record<string, unknown>>(FACTS_SQL, [
      params.documentIds,
      params.validFrom ?? null,
      params.validUntil ?? null,
      params.asOf,
    ]);
    return rows.map((row) => ({
      factId: String(row.id),
      documentId: String(row.document_id),
      subjectKey: String(row.subject_key),
      attributeKey: String(row.attribute_key),
      valueType: String(row.value_type),
      valueText: String(row.value_text),
      validFrom: new Date(row.valid_from as string | Date).toISOString(),
      validUntil: row.valid_until === null ? null : new Date(row.valid_until as string | Date).toISOString(),
      recordedAt: new Date(row.recorded_at as string | Date).toISOString(),
      sourceRevision: Number(row.source_revision),
      evidenceStart: Number(row.evidence_start),
      evidenceEnd: row.evidence_end === null ? null : Number(row.evidence_end),
      evidenceText: row.evidence_text === null ? null : String(row.evidence_text),
    }));
  } catch (error: unknown) {
    if (error instanceof ToolError) {
      throw error;
    }
    throw new ToolError('SQL_FAILED', SQL_FAILED_MESSAGE);
  }
}

/** 1024 维数组 → pgvector 文本字面量（16.6，与 Java 侧 PGvector 等价）。 */
export function toVectorLiteral(vector: readonly number[]): string {
  return '[' + vector.join(',') + ']';
}

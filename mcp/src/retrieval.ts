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
  documentCount: number;
}

/** 16.9 候选放大：min(RAG_CANDIDATE_LIMIT × 库数, 50)。 */
export const CANDIDATE_CAP = 50;

export function candidateLimitFor(categoryCount: number, configuredLimit: number): number {
  if (categoryCount < 1) {
    throw new ToolError('INVALID_PARAMS', '知识库数量至少为 1');
  }
  return Math.min(configuredLimit * categoryCount, CANDIDATE_CAP);
}

const SIMILARITY_DECIMALS = 6;

/** 快照口径：相似度四舍五入到 6 位小数（Java 侧同口径，16.9 快照对比）。 */
export function roundSimilarity(value: number): number {
  return Number(value.toFixed(SIMILARITY_DECIMALS));
}

// 17.6.2 检索谓词。参数：$1 查询向量、$2 库 id 数组、$3 候选数、$4 文档阈值、
// $5 备忘阈值、$6 备忘限额（NULL=不限）、$7 :asOf（起算型时刻与它比较）、
// $8 范围起点、$9 范围终点（不含）、$10 topK、$11 :asOfDayStart（终止型时刻与它比较：
// 时间点只给日期时是那天 00:00:00 北京时间，带时刻或不给时间点时等于 $7；16.9 约定表新增行）。
const CHUNK_SEARCH_SQL = `
WITH nearest AS MATERIALIZED (
    SELECT k.id, k.document_id, k.category_id, k.heading_path,
           k.content, d.title AS document_title, c.name AS category_name,
           d.source_type, d.created_at AS recorded_at,
           1 - (k.embedding <=> CAST($1 AS vector)) AS similarity
    FROM kb_chunk k
    JOIN kb_document d ON d.id = k.document_id
    JOIN kb_category c ON c.id = k.category_id
    LEFT JOIN kb_memo m ON m.document_id = d.id
    WHERE k.category_id = ANY(CAST($2 AS uuid[]))
      AND (d.source_type <> 'MEMO' OR (
            d.created_at <= CAST($7 AS timestamptz)
          AND (m.valid_from   IS NULL OR m.valid_from   <= CAST($7 AS timestamptz))
          AND (m.valid_until IS NULL OR m.valid_until >  CAST($11 AS timestamptz))
          AND (m.superseded_by IS NULL OR m.superseded_at > CAST($11 AS timestamptz))))
      AND (CAST($8 AS timestamptz) IS NULL OR d.created_at >= CAST($8 AS timestamptz))
      AND (CAST($9 AS timestamptz) IS NULL OR d.created_at <  CAST($9 AS timestamptz))
    ORDER BY k.embedding <=> CAST($1 AS vector)
    LIMIT $3
),
scope AS MATERIALIZED (
    SELECT EXISTS (
        SELECT 1 FROM kb_document d
        WHERE d.category_id = ANY(CAST($2 AS uuid[]))
          AND d.source_type <> 'MEMO') AS has_documents
),
kept AS MATERIALIZED (
    SELECT n.*,
           row_number() OVER (PARTITION BY n.source_type = 'MEMO'
                              ORDER BY n.similarity DESC, n.recorded_at DESC, n.id ASC) AS memo_rank
    FROM nearest n
    WHERE (n.source_type <> 'MEMO' AND n.similarity >= $4)
       OR (n.source_type = 'MEMO' AND n.similarity >= $5)
)
SELECT id, document_id, category_id, heading_path, content,
       document_title, category_name, source_type, recorded_at, similarity
FROM kept
WHERE source_type <> 'MEMO'
   OR CAST($6 AS integer) IS NULL
   OR NOT (SELECT has_documents FROM scope)
   OR memo_rank <= CAST($6 AS integer)
ORDER BY similarity DESC, recorded_at DESC, id ASC
LIMIT $10`;

const MATCH_SQL = `
WITH nearest AS MATERIALIZED (
    SELECT c.id, c.name,
           1 - (e.embedding <=> CAST($1 AS vector)) AS similarity
    FROM kb_category_embedding e
    JOIN kb_category c ON c.id = e.category_id
    ORDER BY e.embedding <=> CAST($1 AS vector)
    LIMIT $2
)
SELECT * FROM nearest
WHERE similarity >= $3
ORDER BY similarity DESC, id ASC`;

const LIST_SQL = `
SELECT c.id, c.name, c.description,
       (SELECT COUNT(*) FROM kb_document d WHERE d.category_id = c.id) AS document_count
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
}

/** 多库向量检索：事务内 SET LOCAL + 物化 CTE，输出已按 16.9 排序。 */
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
        params.memoMax,
        params.asOf,
        params.rangeFrom,
        params.rangeUntil,
        params.topK,
        asOfDayStart,
      ]);
      return dedupAndRank(rows.map(mapChunkRow));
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
  };
}

/** 16.9 去重（17.6.5）：内容相同只留输入顺序里的第一条，保序去重；函数本身不改。 */
export function dedupAndRank(rows: readonly RetrievedChunk[]): RetrievedChunk[] {
  const seen = new Set<string>();
  const result: RetrievedChunk[] = [];
  for (const row of rows) {
    if (!seen.has(row.content)) {
      seen.add(row.content);
      result.push({ ...row, rank: result.length + 1 });
    }
  }
  return result;
}

export interface MatchParams {
  queryVector: readonly number[];
  topN: number;
  minSimilarity: number;
}

/** 自动匹配（16.4 工具一）：描述向量最相似的 topN 个库，阈值外滤，不过线一个都不留。 */
export async function matchCategories(client: DbClient, params: MatchParams): Promise<MatchedCategory[]> {
  try {
    return await withRetrievalTransaction(client, async () => {
      const rows = await client.query<MatchRow>(MATCH_SQL, [
        toVectorLiteral(params.queryVector),
        params.topN,
        params.minSimilarity,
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

/** 1024 维数组 → pgvector 文本字面量（16.6，与 Java 侧 PGvector 等价）。 */
export function toVectorLiteral(vector: readonly number[]): string {
  return '[' + vector.join(',') + ']';
}

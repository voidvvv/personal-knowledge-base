// 检索一致性实现（02·16.9 约定表 + 16.4 出参）：物化 CTE、ANY 多库过滤、
// 阈值外滤、跨库去重（保相似度最高）、并列按 chunk id 升序、rank 从 1 开始。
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

const CHUNK_SEARCH_SQL = `
WITH nearest AS MATERIALIZED (
    SELECT k.id, k.document_id, k.category_id, k.heading_path,
           k.content, d.title AS document_title, c.name AS category_name,
           1 - (k.embedding <=> CAST($1 AS vector)) AS similarity
    FROM kb_chunk k
    JOIN kb_document d ON d.id = k.document_id
    JOIN kb_category c ON c.id = k.category_id
    WHERE k.category_id = ANY(CAST($2 AS uuid[]))
    ORDER BY k.embedding <=> CAST($1 AS vector)
    LIMIT $3
)
SELECT * FROM nearest
WHERE similarity >= $4
ORDER BY similarity DESC, id ASC
LIMIT $5`;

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
  topK: number;
}

/** 多库向量检索：事务内 SET LOCAL + 物化 CTE，输出已按 16.9 排序。 */
export async function searchChunksInCategories(client: DbClient, params: SearchParams): Promise<RetrievedChunk[]> {
  try {
    return await withRetrievalTransaction(client, async () => {
      const vectorText = toVectorLiteral(params.queryVector);
      const rows = await client.query<ChunkRow>(CHUNK_SEARCH_SQL, [
        vectorText,
        params.categoryIds,
        params.candidateLimit,
        params.minSimilarity,
        params.topK,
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
  };
}

/** 16.9 去重：内容相同只留第一条（SQL 已按 similarity DESC, id ASC 排序）。 */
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

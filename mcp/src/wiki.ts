import { McpServer } from '@modelcontextprotocol/server';
import { z } from 'zod';
import { withRetrievalTransaction, type DbClient } from './db';
import type { EmbedClient } from './zhipu';
import { searchInSchema, searchSchema } from './tools';

const category = z.uuid().describe('一个知识库的 UUID');
const pageId = z.uuid().describe('已发布 Wiki 页面的 UUID');
const limit = z.number().int().min(1).max(30).optional();
const question = z.string().trim().min(1).max(400);
const pageColumns = `
  id, category_id AS "categoryId", slug, title, page_type AS "pageType", version,
  aliases, published_at AS "publishedAt"
`;

interface WikiContext {
  client: DbClient;
  embed: EmbedClient;
  embeddingModel: string;
}

interface WikiHit {
  id: string;
  title: string;
  excerpt: string;
}

type Execute = (name: string, question: string | null, work: () => Promise<unknown>) => Promise<{
  content: { type: 'text'; text: string }[];
  isError: boolean;
}>;

type AskArgs = z.infer<z.ZodObject<typeof searchInSchema>>;

export async function searchWiki(context: WikiContext, categoryId: string, term: string, take: number,
    suppliedVector?: Promise<number[]>) {
  const escaped = term.replace(/[\\%_]/gu, '\\$&');
  let vector: string | null = null;
  try {
    const coordinates = await (suppliedVector ?? context.embed.embed(term));
    if (coordinates.length > 0 && coordinates.every(Number.isFinite)) {
      vector = `[${coordinates.join(',')}]`;
    }
  } catch {
    // Lexical lookup remains available when embeddings are unavailable.
  }
  return context.client.query<WikiHit>(`
    WITH hits AS (
      SELECT *, CASE
        WHEN lower(slug) = lower($2) OR lower(title) = lower($2)
          OR EXISTS (SELECT 1 FROM unnest(aliases) a WHERE lower(a) = lower($2)) THEN 4
        WHEN title ILIKE $3 OR EXISTS (SELECT 1 FROM unnest(aliases) a WHERE a ILIKE $3) THEN 2
        WHEN markdown ILIKE $3 THEN 1 ELSE 0 END AS lexical,
        CASE WHEN embedding_model = $4 THEN 1 - (embedding <=> $5::vector) END AS semantic
      FROM wiki_visible_page WHERE category_id = $1
    )
    SELECT ${pageColumns}, left(markdown, 520) AS excerpt FROM hits
    WHERE lexical > 0 OR semantic >= 0.62
    ORDER BY lexical DESC, semantic DESC NULLS LAST, updated_at DESC, id
    LIMIT $6
  `, [categoryId, term, `%${escaped}%`, context.embeddingModel, vector, take]);
}

export async function wikiSources(client: DbClient, id: string, take = 80, term = '') {
  return client.query(`
    SELECT e.block_number AS "blockNumber", e.document_id AS "documentId", e.document_title AS "documentTitle",
      e.ingest_revision AS "publishedIngestRevision", e.chunk_id AS "chunkId", e.heading_path AS "headingPath",
      e.chunk_index AS "chunkIndex", e.content_hash AS "contentHash", e.quote, e.quote_start AS "quoteStart"
    FROM wiki_visible_evidence e JOIN kb_chunk raw ON raw.id = e.chunk_id
    WHERE e.page_id = $1
    ORDER BY (SELECT coalesce(sum(CASE WHEN strpos(lower(e.quote), token) > 0 THEN 5 ELSE 0 END
        + CASE WHEN strpos(lower(raw.content), token) > 0 THEN 2 ELSE 0 END), 0)
        FROM unnest($3::text[]) token) DESC, e.block_number, e.position LIMIT $2
  `, [id, take, terms(term)]);
}

function terms(question: string) {
  const normalized = question.normalize('NFKC').toLowerCase().trim();
  return [...new Set([normalized, ...normalized.match(/[\p{L}\p{N}_-]{2,}/gu) ?? []])].filter(Boolean).slice(0, 12);
}

export function registerWikiTools(server: McpServer, context: WikiContext, execute: Execute,
    rawSearch: (args: AskArgs, embed: EmbedClient) => Promise<unknown>) {
  const readOnly = { annotations: { readOnlyHint: true, destructiveHint: false, openWorldHint: false } };
  server.registerTool('search_wiki', {
    ...readOnly, description: '按关键词和语义查找指定知识库的已发布 Wiki 页面。',
    inputSchema: { categoryId: category, query: question, limit },
  }, args => execute('search_wiki', args.query,
    async () => ({ pages: await searchWiki(context, args.categoryId, args.query, args.limit ?? 10) })));
  server.registerTool('get_wiki_page', {
    ...readOnly, description: '读取已发布 Wiki 页面的 Markdown。可按页面 ID 或知识库加名称（含别名）打开。',
    inputSchema: {
      pageId: pageId.optional(), categoryId: category.optional(),
      slug: z.string().trim().min(1).max(140).optional(),
    },
  }, args => execute('get_wiki_page', null, async () => {
    const slug = args.slug?.normalize('NFKC').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '-').replace(/^-+|-+$/g, '');
    const pages = await context.client.query(`
      SELECT ${pageColumns}, markdown, warnings FROM wiki_visible_page
      WHERE id = $1 OR ($1::uuid IS NULL AND category_id = $2 AND (slug = $3 OR $3 = ANY(aliases)))
      ORDER BY (slug = $3) DESC LIMIT 1
    `, [args.pageId ?? null, args.categoryId ?? null, slug ?? null]);
    return { page: pages[0] ?? null };
  }));
  server.registerTool('get_wiki_index', {
    ...readOnly, description: '列出指定知识库的已发布页面，索引类型优先。', inputSchema: { categoryId: category, limit },
  }, args => execute('get_wiki_index', null, async () => ({
    pages: await context.client.query(`
      SELECT ${pageColumns} FROM wiki_visible_page
      WHERE category_id = $1 ORDER BY (page_type = 'INDEX') DESC, title, id LIMIT $2
    `, [args.categoryId, args.limit ?? 30]),
  })));
  server.registerTool('get_wiki_sources', {
    ...readOnly, description: '获取已发布页面逐块对应的原文、分块编号、入库版本及哈希。',
    inputSchema: { pageId },
  }, args => execute('get_wiki_sources', null,
    async () => ({ sources: await wikiSources(context.client, args.pageId) })));
  server.registerTool('get_wiki_backlinks', {
    ...readOnly, description: '列出指向指定 Wiki 页面的已发布页面。', inputSchema: { pageId, limit },
  }, args => execute('get_wiki_backlinks', null, async () => ({
    backlinks: await context.client.query(`
      SELECT page_id AS id, page_slug AS slug, page_title AS title
      FROM wiki_visible_link WHERE target_id = $1 ORDER BY page_title, page_id LIMIT $2
    `, [args.pageId, args.limit ?? 30]),
  })));
  server.registerTool('get_wiki_changes', {
    ...readOnly, description: '查看指定知识库中仍可见的 Wiki 页面发布历史。',
    inputSchema: { categoryId: category, limit },
  }, args => execute('get_wiki_changes', null, async () => ({
    changes: await context.client.query(`
      SELECT page_id AS "pageId", slug, title, version, origin, published_at AS "publishedAt"
      FROM wiki_visible_change WHERE category_id = $1 ORDER BY published_at DESC, page_id, version DESC LIMIT $2
    `, [args.categoryId, args.limit ?? 30]),
  })));
  server.registerTool('list_wiki_issues', {
    ...readOnly, description: '查看已发布 Wiki 页面的冲突、重复内容及无效链接等质量问题。',
    inputSchema: { categoryId: category, limit },
  }, args => execute('list_wiki_issues', null, async () => ({
    issues: await context.client.query(`
      SELECT page_id AS "pageId", slug, title, version, message
      FROM wiki_visible_issue WHERE category_id = $1 ORDER BY title, page_id, message LIMIT $2
    `, [args.categoryId, args.limit ?? 30]),
  })));
  server.registerTool('ask_wiki', {
    ...readOnly,
    description: '为问题收集已发布 Wiki 页面和原文证据，附带常规原文检索。时间筛选及备忘由原文检索处理。',
    inputSchema: { ...searchSchema, knowledgeBaseIds: searchInSchema.knowledgeBaseIds },
  }, args => execute('ask_wiki', args.question, async () => {
    const { question: term, knowledgeBaseIds } = args;
    const time = [args.asOf, args.timeField, args.recordedFrom, args.recordedUntil, args.validFrom,
      args.validUntil, args.occurredFrom, args.occurredUntil];
    let vector: Promise<number[]> | undefined;
    const embed = { embed: () => vector ??= context.embed.embed(term) };
    const raw = await rawSearch(args, embed);
    const temporal = /备忘|日记|记下|有效期|发生时间|当时|曾经|原文|逐字|上个月|上周|去年|今天|昨天|last month|yesterday/iu;
    if (time.some(value => value !== undefined) || temporal.test(term)) {
      return { pages: [], raw };
    }
    try {
      const pages = await withRetrievalTransaction(context.client, async () => {
        const matches = await Promise.all(knowledgeBaseIds.slice(0, 5).map(id =>
          searchWiki(context, id, term.slice(0, 400), 2, embed.embed())));
        return Promise.all(matches.flat().slice(0, 5).map(async page => ({
          ...page, sources: await wikiSources(context.client, page.id, 5, term),
        })));
      });
      return { pages: pages.filter(page => page.sources.length > 0), raw };
    } catch {
      return { pages: [], raw };
    }
  }));
}

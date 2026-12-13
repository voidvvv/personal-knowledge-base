import { useQuery } from '@tanstack/react-query'
import { z } from 'zod'
import { request } from '@/shared/api/client'

const statusSchema = z.object({ enabled: z.boolean(), autoCompileEnabled: z.boolean(), chatEnabled: z.boolean() })
const policySchema = z.object({ categoryId: z.string(), enabled: z.boolean(), autoCompile: z.boolean(), autoPublish: z.boolean() })
export const pageTypes = ['INDEX', 'CONCEPT', 'ENTITY', 'GUIDE', 'DECISION', 'SYNTHESIS'] as const
const pageTypeSchema = z.enum(pageTypes)
const summary = z.object({
  id: z.string(), categoryId: z.string(), slug: z.string(), version: z.number(), pageType: pageTypeSchema,
  title: z.string(), aliases: z.array(z.string()), publishedAt: z.string(),
})
const page = z.object({
  id: z.string(), categoryId: z.string(), slug: z.string(), currentVersion: z.number().nullable(),
  protectedPage: z.boolean(),
})
const citation = z.object({ chunkId: z.string(), quote: z.string() })
const block = z.object({ markdown: z.string(), citations: z.array(citation) })
const version = z.object({
  pageId: z.string(), version: z.number(), baseVersion: z.number().nullable(), state: z.string(),
  origin: z.string(), pageType: pageTypeSchema, title: z.string(), markdown: z.string(),
  blocks: z.array(block), aliases: z.array(z.string()), warnings: z.array(z.string()),
  createdAt: z.string(), publishedAt: z.string().nullable(),
})
const evidence = z.object({
  blockNumber: z.number(), documentId: z.string(), publishedIngestRevision: z.number(),
  chunkId: z.string(), headingPath: z.string().nullable(), chunkIndex: z.number(),
  contentHash: z.string(), quote: z.string(), quoteStart: z.number(), documentTitle: z.string(),
})
const source = z.object({
  chunkId: z.string(), documentId: z.string(), revision: z.number(), chunkIndex: z.number(),
  headingPath: z.string().nullable(), documentTitle: z.string(), content: z.string(),
})
const link = z.object({ id: z.string(), slug: z.string(), title: z.string() })
const detail = z.object({
  page, version, sources: z.array(evidence), links: z.array(link), backlinks: z.array(link),
})
const review = z.object({ page, version })
const task = z.object({
  id: z.string(), categoryId: z.string(), documentId: z.string(), ingestRevision: z.number(),
  state: z.string(), attempts: z.number(), errorMessage: z.string().nullable(),
  model: z.string().nullable(), promptTokens: z.number().nullable(), completionTokens: z.number().nullable(),
  updatedAt: z.string(),
})
const hit = z.object({ page: summary, excerpt: z.string(), sources: z.array(evidence) })
const change = z.object({
  pageId: z.string(), slug: z.string(), title: z.string(), version: z.number(),
  origin: z.string(), publishedAt: z.string(),
})
const diff = z.object({ kind: z.string(), text: z.string() })
const issues = z.object({
  items: z.array(z.object({
    pageId: z.string(), slug: z.string(), title: z.string(), version: z.number(), kind: z.string(), message: z.string(),
  })),
  lastRun: z.object({ checkedAt: z.string(), pagesChecked: z.number(), issueCount: z.number() }).nullable(),
})

export type WikiPolicy = z.infer<typeof policySchema>
export type WikiSummary = z.infer<typeof summary>
export type WikiVersion = z.infer<typeof version>
export type WikiDetail = z.infer<typeof detail>
export type WikiReview = z.infer<typeof review>
export type WikiEvidence = z.infer<typeof evidence>
export type WikiBlock = z.infer<typeof block>
export type WikiPageType = z.infer<typeof pageTypeSchema>
export type WikiSource = z.infer<typeof source>
export interface WikiDraft {
  slug: string
  title: string
  pageType: WikiPageType
  aliases: string[]
  blocks: WikiBlock[]
  conflicts: string[]
}

function body(method: 'POST' | 'PUT', value: unknown) {
  return { method, body: JSON.stringify(value) }
}

function categoryPath(id: string) { return `/wiki/categories/${id}` }
function pagePath(id: string) { return `/wiki/pages/${id}` }

export const wiki = {
  status: () => request(statusSchema, '/wiki/status'),
  policies: () => request(z.array(policySchema), '/wiki/policies'),
  savePolicy: (policy: WikiPolicy) => request(policySchema, `/wiki/policies/${policy.categoryId}`, body('PUT', policy)),
  index: (category: string) => request(z.array(summary), categoryPath(category) + '/pages'),
  search: (category: string, query: string) =>
    request(z.object({ pages: z.array(hit), originalSources: z.array(source) }),
      categoryPath(category) + '/lookup?q=' + encodeURIComponent(query)),
  detail: (id: string) => request(detail, pagePath(id)),
  bySlug: (category: string, slug: string) => request(detail, `${categoryPath(category)}/pages/${encodeURIComponent(slug)}`),
  issues: (category: string) => request(issues, categoryPath(category) + '/issues'),
  reviews: (category: string) => request(z.array(review), categoryPath(category) + '/reviews'),
  tasks: (category: string) => request(z.array(task), categoryPath(category) + '/tasks'),
  changes: (category: string) => request(z.array(change), categoryPath(category) + '/changes'),
  history: (id: string) => request(z.array(version), pagePath(id) + '/history'),
  evidence: (id: string, number: number) => request(z.array(evidence), `${pagePath(id)}/history/${number}/sources`),
  diff: (id: string, from: number, to: number) => request(z.array(diff), `${pagePath(id)}/diff?from=${from}&to=${to}`),
  sources: (category: string, document: string, offset: number) =>
    request(z.array(source), `${categoryPath(category)}/documents/${document}/sources?offset=${offset}`),
  compile: (document: string) => request(task, `/wiki/documents/${document}/compile`, { method: 'POST' }),
  retry: (id: string) => request(task, `/wiki/tasks/${id}/retry`, { method: 'POST' }),
  edit: (category: string, baseVersion: number | null, draft: WikiDraft) =>
    request(review, categoryPath(category) + '/edits', body('POST', { baseVersion, draft })),
  decide: (id: string, number: number, publish: boolean) =>
    request(review, `${pagePath(id)}/history/${number}/decision`, body('POST', { publish })),
  rollback: (id: string, number: number, baseVersion: number | null) =>
    request(review, `${pagePath(id)}/history/${number}/rollback`, body('POST', { baseVersion })),
  protect: (id: string, protectedPage: boolean) =>
    request(page, pagePath(id) + '/protection', body('PUT', { protectedPage })),
  capture: (message: string, categoryId: string) =>
    request(review, `/wiki/messages/${message}/capture`, body('POST', { categoryId })),
}

export function useWikiStatus(enabled = true) {
  return useQuery({ queryKey: ['wiki-status'], queryFn: wiki.status, enabled, staleTime: 300_000, retry: false })
}

import { z } from 'zod'
import { request } from './client'

const impactSchema = z.object({
  categoryName: z.string(), confirmation: z.string(), allowed: z.boolean(),
  documents: z.array(z.object({ id: z.uuid(), title: z.string(), generation: z.number(), status: z.string(), revisions: z.number() })),
  versions: z.array(z.object({
    id: z.uuid(), title: z.string(), version: z.number(), state: z.string(), mixed: z.boolean(), current: z.boolean(),
  })),
  sessions: z.number(), citations: z.number(),
})

export type Impact = z.infer<typeof impactSchema>

export function fetchImpact(scope: 'documents' | 'categories', id: string, destination?: string) {
  const query = destination ? '?destination=' + encodeURIComponent(destination) : ''
  return request(impactSchema, `/${scope}/${id}/delete-impact${query}`)
}

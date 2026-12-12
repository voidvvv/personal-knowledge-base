/**
 * Cloudflare Pages Functions 的最小上下文类型（不引入 @cloudflare/workers-types，
 * 使同一份代码可在 Node 24 的 Vite dev 插件与单元测试中直接运行）。
 */
import type { WorkerEnv } from './config.ts'

export interface PagesContext {
  readonly request: Request
  readonly env: WorkerEnv
  readonly params: Record<string, string | string[]>
  readonly next: () => Promise<Response>
}

export type PagesFunction = (context: PagesContext) => Promise<Response>

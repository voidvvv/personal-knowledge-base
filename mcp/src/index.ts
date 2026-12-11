// 服务入口（02·16.3/16.12）：/mcp（Streamable HTTP 无状态）与 /admin/logs（只读日志）。
// /mcp 处理顺序：Origin 校验 → 限流（按收到令牌哈希的内存计数）→ 令牌校验 → 协议处理；
// 任一步失败立即返回。/mcp 与 /admin/logs 都带 CORS 头并处理 OPTIONS 预检（204）。
import { createMcpHandler } from 'agents/mcp';
import { jsonResponse, corsHeadersFor, isCorsRequestPath } from './cors';
import { isOriginAllowed, parseAllowedOrigins } from './origin';
import { createRateLimiter, type RateLimiter } from './rate-limit';
import { extractBearerToken, hashToken } from './token';
import { verifyToken } from './token-store';
import { createDbClient } from './db';
import { listRecentLogs } from './admin-logs';
import { createEmbedClient } from './zhipu';
import { parseConfig } from './env';
import { createKbMcpServer } from './mcp-server';

let limiter: RateLimiter | null = null;
let limiterLimit = -1;

function getRateLimiter(limit: number): RateLimiter {
  if (limiter === null || limiterLimit !== limit) {
    limiter = createRateLimiter(limit);
    limiterLimit = limit;
  }
  return limiter;
}

export default {
  async fetch(request: Request, env: Parameters<typeof parseConfig>[0], ctx: ExecutionContext): Promise<Response> {
    const url = new URL(request.url);
    if (!isCorsRequestPath(url.pathname)) {
      return jsonResponse({ error: 'not found' }, 404, {});
    }
    const allowedOrigins = parseAllowedOrigins(env.MCP_ALLOWED_ORIGINS);
    const cors = corsHeadersFor(request.headers.get('Origin'), allowedOrigins);
    if (request.method === 'OPTIONS') {
      return new Response(null, { status: 204, headers: cors });
    }
    if (!isOriginAllowed(request.headers.get('Origin'), allowedOrigins)) {
      return jsonResponse({ error: 'origin not allowed' }, 403, cors);
    }
    const token = extractBearerToken(request.headers.get('Authorization'));
    const tokenKey = await hashToken(token ?? '');
    if (url.pathname === '/mcp') {
      // 配置解析只挂在 MCP 协议端点（F4，2026-12-07）：任一配置变量非法时
      // /admin/logs 不被连坐 500，日志接口保持可用（观测通道不因配置错误先挂）。
      const config = parseConfig(env);
      return handleMcp(request, env, ctx, config, cors, token, tokenKey);
    }
    return handleAdminLogs(request, env, cors, token);
  },
};

async function handleMcp(request: Request, env: Parameters<typeof parseConfig>[0], ctx: ExecutionContext,
    config: ReturnType<typeof parseConfig>, cors: Record<string, string>, token: string | null, tokenKey: string): Promise<Response> {
  if (!getRateLimiter(config.rateLimitPerMin).check(tokenKey, Date.now())) {
    return jsonResponse({ error: 'rate limited' }, 429, { ...cors, 'Retry-After': '60' });
  }
  const verification = await verifyWithDb(env, token);
  if (!verification.found) {
    return jsonResponse({ error: 'unauthorized: missing or wrong bearer token' }, 401, cors);
  }
  if (request.method !== 'POST') {
    return jsonResponse({ error: 'method not allowed' }, 405, cors);
  }
  return dispatchProtocol(request, env, ctx, config, cors, verification.label as string);
}

async function handleAdminLogs(request: Request, env: Parameters<typeof parseConfig>[0],
    cors: Record<string, string>, token: string | null): Promise<Response> {
  const verification = await verifyWithDb(env, token);
  if (!verification.found) {
    return jsonResponse({ error: 'unauthorized: missing or wrong bearer token' }, 401, cors);
  }
  if (request.method !== 'GET') {
    return jsonResponse({ error: 'method not allowed' }, 405, cors);
  }
  const limit = parseLogsLimit(new URL(request.url).searchParams.get('limit'));
  if (limit === null) {
    return jsonResponse({ error: 'limit 须为 1-500 的整数' }, 400, cors);
  }
  const client = createDbClient(connectionStringOf(env));
  try {
    const logs = await listRecentLogs(client, limit);
    return jsonResponse({ logs, count: logs.length }, 200, cors);
  } finally {
    void client.end().catch(() => undefined);
  }
}

function parseLogsLimit(raw: string | null): number | null {
  if (raw === null || raw === '') {
    return 100;
  }
  const value = Number(raw);
  if (!Number.isInteger(value) || value < 1 || value > 500) {
    return null;
  }
  return value;
}

async function dispatchProtocol(request: Request, env: Parameters<typeof parseConfig>[0],
    ctx: ExecutionContext, config: ReturnType<typeof parseConfig>, cors: Record<string, string>, tokenLabel: string): Promise<Response> {
  const connectionString = connectionStringOf(env);
  const client = createDbClient(connectionString);
  const embed = createEmbedClient(env.ZAI_API_KEY, config.embeddingModel, config.embeddingDimensions);
  const handler = createMcpHandler(() => createKbMcpServer({
    client,
    clientEnd: () => client.end(),
    embed,
    config,
    tokenLabel,
    connectionString,
    waitUntil: (promise: Promise<unknown>) => {
      ctx.waitUntil(promise);
    },
  }));
  return await handler(request, env as never, ctx);
}

async function verifyWithDb(env: Parameters<typeof parseConfig>[0], token: string | null) {
  const client = createDbClient(connectionStringOf(env));
  try {
    return await verifyToken(client, await hashToken(token ?? ''));
  } finally {
    void client.end().catch(() => undefined);
  }
}

function connectionStringOf(env: Parameters<typeof parseConfig>[0]): string {
  return env.HYPERDRIVE.connectionString;
}


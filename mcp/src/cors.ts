// CORS（02·16.12）：/mcp 与 /admin/logs 的响应头与 OPTIONS 预检。
// 允许列表与 Origin 校验同源变量 MCP_ALLOWED_ORIGINS；CLI 客户端不发 Origin，不受影响。
const CORS_PATHS = new Set(['/mcp', '/admin/logs']);

const ALLOW_HEADERS = 'Authorization, Content-Type, Accept, Mcp-Session-Id, MCP-Protocol-Version';
const ALLOW_METHODS = 'GET, POST, OPTIONS';

export function isCorsRequestPath(pathname: string): boolean {
  return CORS_PATHS.has(pathname);
}

export function corsHeadersFor(origin: string | null, allowedOrigins: readonly string[]): Record<string, string> {
  if (origin === null || !allowedOrigins.includes(origin)) {
    return {};
  }
  return {
    'Access-Control-Allow-Origin': origin,
    'Access-Control-Allow-Headers': ALLOW_HEADERS,
    'Access-Control-Allow-Methods': ALLOW_METHODS,
    Vary: 'Origin',
  };
}

export function jsonResponse(body: unknown, status: number, extraHeaders: Record<string, string>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...extraHeaders },
  });
}

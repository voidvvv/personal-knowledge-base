// 服务入口分派（02·16.3）：/admin/logs 不依赖 MCP 配置变量——任一配置变量非法时
// 日志接口不被连坐（M3 评审 F4，2026-12-07）；/mcp 仍执行配置解析与边界校验。
// 令牌校验与日志读取打桩：本测试不连任何数据库。
import { describe, expect, it, vi } from 'vitest';
import worker from '../../src/index';
import type { Env } from '../../src/env';

const { verifyTokenMock, listRecentLogsMock, createDbClientMock } = vi.hoisted(() => ({
  verifyTokenMock: vi.fn(),
  listRecentLogsMock: vi.fn(),
  createDbClientMock: vi.fn(),
}));

vi.mock('../../src/token-store', () => ({ verifyToken: verifyTokenMock }));
vi.mock('../../src/admin-logs', () => ({ listRecentLogs: listRecentLogsMock }));
vi.mock('../../src/db', () => ({ createDbClient: createDbClientMock }));
// agents 包的 dist 无条件 import cloudflare:workers（仅 workerd 提供），Node 下按工厂 mock
// 替换、不加载原模块，让 index.ts 的模块图在 vitest（node 环境）可加载。
vi.mock('agents/mcp', () => ({ createMcpHandler: () => async () => new Response(null, { status: 200 }) }));

function baseEnv(): Env {
  return {
    HYPERDRIVE: { connectionString: 'postgres://kb_dev:pw@localhost:5433/knowledge_base_m3fix' },
    ZAI_API_KEY: 'unit-test-dummy',
    MCP_ALLOWED_ORIGINS: 'http://localhost:5173,http://localhost:5175',
    KB_MATCH_TOP_N: '3',
    KB_MATCH_MIN_SIMILARITY: '0.5',
    RAG_TOP_K: '5',
    RAG_MIN_SIMILARITY: '0.5',
    RAG_MEMO_MIN_SIMILARITY: '0.5',
    RAG_MEMO_MAX_IN_CONTEXT: '0',
    RAG_CANDIDATE_LIMIT: '10',
    MCP_RATE_LIMIT_PER_MIN: '60',
  };
}

function ctxWithWaitUntil(): ExecutionContext {
  return { waitUntil: () => undefined } as unknown as ExecutionContext;
}

function adminLogsRequest(): Request {
  return new Request('http://localhost:8788/admin/logs?limit=3', {
    headers: { Authorization: 'Bearer kbmcp_unit_test_token', Origin: 'http://localhost:5173' },
  });
}

describe('服务入口分派（02·16.3）', () => {
  it('任一配置变量非法时 /admin/logs 不被连坐，正常返回日志（F4）', async () => {
    verifyTokenMock.mockResolvedValue({ found: true, label: 'logs-test' });
    listRecentLogsMock.mockResolvedValue([{
      id: '11111111-1111-4111-8111-111111111111',
      tokenLabel: 'logs-test',
      toolName: 'list_knowledge_bases',
      status: 'OK',
      durationMs: 12,
      errorCode: null,
      errorMessage: null,
      questionSnippet: null,
      createdAt: '2026-12-07T00:00:00.000Z',
    }]);
    createDbClientMock.mockReturnValue({ query: async () => [], end: async () => undefined });

    const env: Env = { ...baseEnv(), KB_MATCH_TOP_N: 'not-a-number' };
    const response = await worker.fetch(adminLogsRequest(), env, ctxWithWaitUntil());

    expect(response.status).toBe(200);
    const body = await response.json() as { logs: unknown[]; count: number };
    expect(body.count).toBe(1);
    expect(listRecentLogsMock).toHaveBeenCalledWith(expect.anything(), 3);
    expect(verifyTokenMock).toHaveBeenCalledTimes(1);
  });

  it('/mcp 在同一非法配置下仍执行配置解析（抛配置错误，配置校验只挂 /mcp）', async () => {
    const env: Env = { ...baseEnv(), KB_MATCH_TOP_N: 'not-a-number' };
    const request = new Request('http://localhost:8788/mcp', {
      method: 'POST',
      headers: { Authorization: 'Bearer kbmcp_unit_test_token', Origin: 'http://localhost:5173' },
      body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/list' }),
    });
    await expect(worker.fetch(request, env, ctxWithWaitUntil())).rejects.toThrow('配置项');
  });

  it('/admin/logs 令牌校验不被绕过：无效令牌 401（F4 改动不放松校验）', async () => {
    verifyTokenMock.mockResolvedValue({ found: false, label: null });
    createDbClientMock.mockReturnValue({ query: async () => [], end: async () => undefined });
    const env: Env = baseEnv();
    const request = new Request('http://localhost:8788/admin/logs', {
      headers: { Authorization: 'Bearer kbmcp_wrong' },
    });
    const response = await worker.fetch(request, env, ctxWithWaitUntil());
    expect(response.status).toBe(401);
  });
});

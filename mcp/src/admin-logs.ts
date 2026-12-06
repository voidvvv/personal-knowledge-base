// GET /admin/logs（02·16.8）：带访问令牌返回最近 N 条调用日志。
import type { DbClient } from './db';
import { SQL_FAILED_MESSAGE, ToolError } from './errors';

export interface AdminLogRow {
  id: string;
  tokenLabel: string;
  toolName: string;
  status: string;
  durationMs: number;
  errorCode: string | null;
  errorMessage: string | null;
  questionSnippet: string | null;
  createdAt: string;
}

export async function listRecentLogs(client: DbClient, limit: number): Promise<AdminLogRow[]> {
  try {
    const rows = await client.query<LogRow>(
      'SELECT id, token_label, tool_name, status, duration_ms, error_code, error_message,'
      + ' question_snippet, created_at FROM kb_mcp_call_log'
      + ' ORDER BY created_at DESC, id DESC LIMIT $1',
      [limit],
    );
    return rows.map(mapLogRow);
  } catch {
    throw new ToolError('SQL_FAILED', SQL_FAILED_MESSAGE);
  }
}

interface LogRow {
  id: string;
  token_label: string;
  tool_name: string;
  status: string;
  duration_ms: number;
  error_code: string | null;
  error_message: string | null;
  question_snippet: string | null;
  created_at: Date;
}

function mapLogRow(row: LogRow): AdminLogRow {
  return {
    id: String(row.id),
    tokenLabel: String(row.token_label),
    toolName: String(row.tool_name),
    status: String(row.status),
    durationMs: Number(row.duration_ms),
    errorCode: row.error_code,
    errorMessage: row.error_message,
    questionSnippet: row.question_snippet,
    createdAt: row.created_at.toISOString(),
  };
}

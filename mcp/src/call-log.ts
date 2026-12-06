// 运行日志（02·16.8）：每次工具调用异步写一行 kb_mcp_call_log（响应返回后 ctx.waitUntil）。
import { createDbClient, type DbClient } from './db';

export interface CallLogEntry {
  tokenLabel: string;
  toolName: string;
  status: 'OK' | 'FAILED';
  durationMs: number;
  errorCode: string | null;
  errorMessage: string | null;
  questionSnippet: string | null;
}

const ERROR_MESSAGE_MAX = 500;
const QUESTION_SNIPPET_MAX = 200;

const INSERT_SQL = `
INSERT INTO kb_mcp_call_log
    (id, token_label, tool_name, status, duration_ms, error_code, error_message, question_snippet)
VALUES
    (gen_random_uuid(), $1, $2, $3, $4, $5, $6, $7)`;

export function truncate(value: string, maxLength: number): string {
  return value.length <= maxLength ? value : value.slice(0, maxLength);
}

/** 写一行日志；失败静默（waitUntil 内，不影响工具调用结果，02·16.8 取舍说明）。 */
export async function writeCallLog(connectionString: string, entry: CallLogEntry): Promise<void> {
  const client = createDbClient(connectionString);
  try {
    await client.query(INSERT_SQL, [
      entry.tokenLabel,
      entry.toolName,
      entry.status,
      entry.durationMs,
      entry.errorCode,
      entry.errorMessage === null ? null : truncate(entry.errorMessage, ERROR_MESSAGE_MAX),
      entry.questionSnippet === null ? null : truncate(entry.questionSnippet, QUESTION_SNIPPET_MAX),
    ]);
  } catch {
    // 16.8：写库失败不影响工具调用结果；日志表不是审计级，丢一条可接受。
  } finally {
    await client.end().catch(() => undefined);
  }
}

export type { DbClient };

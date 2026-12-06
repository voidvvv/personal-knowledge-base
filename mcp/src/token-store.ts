// 访问令牌校验（02·16.5）：SHA-256(收到的令牌) → 查 kb_mcp_token（哈希相等且未作废）。
import type { DbClient } from './db';
import { SQL_FAILED_MESSAGE, ToolError } from './errors';

export interface TokenVerification {
  found: boolean;
  label: string | null;
}

export async function verifyToken(client: DbClient, tokenHash: string): Promise<TokenVerification> {
  const rows = await client.query<TokenRow>(
    'SELECT label FROM kb_mcp_token WHERE token_hash = $1 AND revoked_at IS NULL',
    [tokenHash],
  ).catch(() => {
    throw new ToolError('SQL_FAILED', SQL_FAILED_MESSAGE);
  });
  if (rows.length === 0) {
    return { found: false, label: null };
  }
  return { found: true, label: String(rows[0].label) };
}

interface TokenRow {
  label: string;
}

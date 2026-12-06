// 访问令牌工具（02·16.5）：SHA-256 哈希（64 位十六进制小写）与 Bearer 头解析。
const TOKEN_PREFIX = 'kbmcp_';

export async function hashToken(token: string): Promise<string> {
  const bytes = new TextEncoder().encode(token);
  const digest = await crypto.subtle.digest('SHA-256', bytes);
  return hexLower(new Uint8Array(digest));
}

function hexLower(bytes: Uint8Array): string {
  let text = '';
  for (const byte of bytes) {
    text += byte.toString(16).padStart(2, '0');
  }
  return text;
}

export function extractBearerToken(header: string | null): string | null {
  if (header === null) {
    return null;
  }
  const match = header.match(/^Bearer\s+(.+)$/i);
  return match === null ? null : match[1].trim();
}

/** 签发用：kbmcp_ 前缀 + 43 字符 Base64URL（256 位熵，02·16.5 令牌格式）。 */
export function looksLikeIssuedToken(token: string): boolean {
  return token.startsWith(TOKEN_PREFIX) && token.length === TOKEN_PREFIX.length + 43;
}

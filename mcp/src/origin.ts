// Origin 允许列表校验（02·16.3）：无 Origin（CLI 客户端）放行；带 Origin 不在列表 → 拒绝。
export function parseAllowedOrigins(raw: string | undefined): string[] {
  return (raw ?? '')
    .split(',')
    .map((item) => item.trim())
    .filter((item) => item !== '');
}

export function isOriginAllowed(origin: string | null, allowedOrigins: readonly string[]): boolean {
  if (origin === null || origin === '') {
    return true;
  }
  return allowedOrigins.includes(origin);
}

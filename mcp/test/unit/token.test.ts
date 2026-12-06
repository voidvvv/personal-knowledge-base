import { describe, expect, it } from 'vitest';
import { createHash } from 'node:crypto';
import { extractBearerToken, hashToken, looksLikeIssuedToken } from '../../src/token';

describe('令牌哈希（02·16.5）', () => {
  it('SHA-256 十六进制小写，与 node:crypto 一致', async () => {
    await expect(hashToken('kbmcp_abc')).resolves.toBe(createHash('sha256').update('kbmcp_abc').digest('hex'));
  });

  it('空串哈希等于标准向量', async () => {
    await expect(hashToken('')).resolves.toBe('e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855');
  });

  it('Bearer 头解析（大小写不敏感，多空白容忍）', () => {
    expect(extractBearerToken('Bearer abc')).toBe('abc');
    expect(extractBearerToken('bearer abc')).toBe('abc');
    expect(extractBearerToken('Bearer   abc  ')).toBe('abc');
    expect(extractBearerToken(null)).toBeNull();
    expect(extractBearerToken('Basic abc')).toBeNull();
    expect(extractBearerToken('Bearer')).toBeNull();
  });

  it('签发格式校验：kbmcp_ + 43 字符 Base64URL', () => {
    const sample = 'kbmcp_' + 'A'.repeat(43);
    expect(looksLikeIssuedToken(sample)).toBe(true);
    expect(looksLikeIssuedToken('kbmcp_short')).toBe(false);
    expect(looksLikeIssuedToken('other_' + 'A'.repeat(43))).toBe(false);
  });
});

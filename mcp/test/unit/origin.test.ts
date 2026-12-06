import { describe, expect, it } from 'vitest';
import { isOriginAllowed, parseAllowedOrigins } from '../../src/origin';

describe('来源校验（02·16.3）', () => {
  it('无 Origin 放行（CLI 客户端不发 Origin）', () => {
    expect(isOriginAllowed(null, ['http://localhost:5173'])).toBe(true);
    expect(isOriginAllowed('', ['http://localhost:5173'])).toBe(true);
  });

  it('允许列表内的 Origin 放行', () => {
    const allowed = parseAllowedOrigins('http://localhost:5173, http://127.0.0.1:5173');
    expect(isOriginAllowed('http://localhost:5173', allowed)).toBe(true);
    expect(isOriginAllowed('http://127.0.0.1:5173', allowed)).toBe(true);
  });

  it('不在允许列表的 Origin 拒绝', () => {
    const allowed = parseAllowedOrigins('http://localhost:5173,http://127.0.0.1:1');
    expect(isOriginAllowed('http://evil.example', allowed)).toBe(false);
    expect(isOriginAllowed('http://localhost:5175', allowed)).toBe(false);
  });

  it('CSV 解析容忍空段与空白', () => {
    expect(parseAllowedOrigins(' a ,  b ,,')).toEqual(['a', 'b']);
    expect(parseAllowedOrigins(undefined)).toEqual([]);
    expect(parseAllowedOrigins('')).toEqual([]);
  });
});

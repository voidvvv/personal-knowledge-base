import { describe, expect, it } from 'vitest';
import { z } from 'zod';
import { assertLimitAllowed, hasTimeArgs } from '../../src/mcp-server';
import { ToolError } from '../../src/errors';
import { searchInSchema, searchSchema } from '../../src/tools';

const UUID_OK = '11111111-1111-4111-8111-111111111111';
const UUID_BAD = 'not-a-uuid';

/** SDK v2 registerTool 收到 ZodRawShape 后包 z.object 的等价校验路径。 */
function parseShape(shape: Record<string, z.ZodType>, args: unknown) {
  return z.object(shape).safeParse(args);
}

describe('工具入参校验（02·16.4）', () => {
  it('search：question 必填、1-4000；limit 1-50 整数（无时间时上限 10 由工具层校验）', () => {
    expect(parseShape(searchSchema, { question: '问题' }).success).toBe(true);
    expect(parseShape(searchSchema, { question: '问题', limit: 5 }).success).toBe(true);
    expect(parseShape(searchSchema, { question: '问题', limit: 50 }).success).toBe(true);
    expect(parseShape(searchSchema, { question: '' }).success).toBe(false);
    expect(parseShape(searchSchema, { question: 'x'.repeat(4001) }).success).toBe(false);
    expect(parseShape(searchSchema, { question: '问题', limit: 0 }).success).toBe(false);
    expect(parseShape(searchSchema, { question: '问题', limit: 51 }).success).toBe(false);
    expect(parseShape(searchSchema, { question: '问题', limit: 1.5 }).success).toBe(false);
    expect(parseShape(searchSchema, {} ).success).toBe(false);
  });

  it('search：includeMemos 可选布尔，默认由工具层按 true 处理', () => {
    expect(parseShape(searchSchema, { question: '问题', includeMemos: true }).success).toBe(true);
    expect(parseShape(searchSchema, { question: '问题', includeMemos: false }).success).toBe(true);
    expect(parseShape(searchSchema, { question: '问题', includeMemos: 'yes' }).success).toBe(false);
  });

  it('search：非法参数报文指明参数名', () => {
    const badQuestion = parseShape(searchSchema, { question: '' });
    if (badQuestion.success) throw new Error('should fail');
    expect(JSON.stringify(badQuestion.error.issues)).toContain('question');
    const badLimit = parseShape(searchSchema, { question: '问题', limit: 0 });
    if (badLimit.success) throw new Error('should fail');
    expect(JSON.stringify(badLimit.error.issues)).toContain('limit');
  });

  it('search_in：knowledgeBaseIds 1-10 个 UUID，limit 与时间参数同上', () => {
    expect(parseShape(searchInSchema, { question: '问题', knowledgeBaseIds: [UUID_OK] }).success).toBe(true);
    expect(parseShape(searchInSchema, {
      question: '问题', knowledgeBaseIds: [UUID_OK], includeMemos: false, limit: 50,
      asOf: '2026-12-10',
    }).success).toBe(true);
    expect(parseShape(searchInSchema, { question: '问题', knowledgeBaseIds: [] }).success).toBe(false);
    expect(parseShape(searchInSchema, { question: '问题', knowledgeBaseIds: new Array(11).fill(UUID_OK) }).success).toBe(false);
    expect(parseShape(searchInSchema, { question: '问题', knowledgeBaseIds: [UUID_BAD] }).success).toBe(false);
    expect(JSON.stringify(parseShape(searchInSchema, { question: '问题', knowledgeBaseIds: [UUID_BAD] }).success === false
      ? (parseShape(searchInSchema, { question: '问题', knowledgeBaseIds: [UUID_BAD] }) as { error: z.ZodError }).error.issues
      : [])).toContain('knowledgeBaseIds');
  });
});

describe('limit 边界（docs/06 §2.9：带时间 1-50，无时间保持 1-10）', () => {
  it('无时间参数：1-10 通过，11 拒绝并指明 limit 与时间参数', () => {
    expect(hasTimeArgs({})).toBe(false);
    expect(() => assertLimitAllowed({ limit: 10 })).not.toThrow();
    expect(() => assertLimitAllowed({ limit: 11 })).toThrow(ToolError);
    expect(() => assertLimitAllowed({ limit: 11 })).toThrow(/limit/);
    expect(() => assertLimitAllowed({ limit: 11 })).toThrow(/时间参数/);
    expect(() => assertLimitAllowed({ limit: 51 })).toThrow(/1-50/);
  });

  it('带任一时间参数：允许到 50，51 拒绝', () => {
    expect(hasTimeArgs({ asOf: '2026-12-10' })).toBe(true);
    expect(hasTimeArgs({ timeField: 'recorded' })).toBe(true);
    expect(hasTimeArgs({ recordedFrom: '2026-12-01' })).toBe(true);
    expect(hasTimeArgs({ validUntil: '2026-12-31' })).toBe(true);
    expect(hasTimeArgs({ occurredFrom: '2026-12-01' })).toBe(true);
    expect(() => assertLimitAllowed({ limit: 50, asOf: '2026-12-10' })).not.toThrow();
    expect(() => assertLimitAllowed({ limit: 50, recordedFrom: '2026-12-01' })).not.toThrow();
    expect(() => assertLimitAllowed({ limit: 51, asOf: '2026-12-10' })).toThrow(/1-50/);
  });
});

import { describe, expect, it } from 'vitest';
import { z } from 'zod';
import { searchInSchema, searchSchema } from '../../src/tools';

const UUID_OK = '11111111-1111-4111-8111-111111111111';
const UUID_BAD = 'not-a-uuid';

/** SDK v2 registerTool 收到 ZodRawShape 后包 z.object 的等价校验路径。 */
function parseShape(shape: Record<string, z.ZodType>, args: unknown) {
  return z.object(shape).safeParse(args);
}

describe('工具入参校验（02·16.4）', () => {
  it('search：question 必填、1-4000；limit 1-10 整数、可缺省默认 5', () => {
    expect(parseShape(searchSchema, { question: '问题' }).success).toBe(true);
    expect(parseShape(searchSchema, { question: '问题', limit: 5 }).success).toBe(true);
    expect(parseShape(searchSchema, { question: '' }).success).toBe(false);
    expect(parseShape(searchSchema, { question: 'x'.repeat(4001) }).success).toBe(false);
    expect(parseShape(searchSchema, { question: '问题', limit: 0 }).success).toBe(false);
    expect(parseShape(searchSchema, { question: '问题', limit: 11 }).success).toBe(false);
    expect(parseShape(searchSchema, { question: '问题', limit: 1.5 }).success).toBe(false);
    expect(parseShape(searchSchema, {} ).success).toBe(false);
  });

  it('search：非法参数报文指明参数名', () => {
    const badQuestion = parseShape(searchSchema, { question: '' });
    if (badQuestion.success) throw new Error('should fail');
    expect(JSON.stringify(badQuestion.error.issues)).toContain('question');
    const badLimit = parseShape(searchSchema, { question: '问题', limit: 0 });
    if (badLimit.success) throw new Error('should fail');
    expect(JSON.stringify(badLimit.error.issues)).toContain('limit');
  });

  it('search_in：knowledgeBaseIds 1-10 个 UUID', () => {
    expect(parseShape(searchInSchema, { question: '问题', knowledgeBaseIds: [UUID_OK] }).success).toBe(true);
    expect(parseShape(searchInSchema, { question: '问题', knowledgeBaseIds: [] }).success).toBe(false);
    expect(parseShape(searchInSchema, { question: '问题', knowledgeBaseIds: new Array(11).fill(UUID_OK) }).success).toBe(false);
    expect(parseShape(searchInSchema, { question: '问题', knowledgeBaseIds: [UUID_BAD] }).success).toBe(false);
    expect(JSON.stringify(parseShape(searchInSchema, { question: '问题', knowledgeBaseIds: [UUID_BAD] }).success === false
      ? (parseShape(searchInSchema, { question: '问题', knowledgeBaseIds: [UUID_BAD] }) as { error: z.ZodError }).error.issues
      : [])).toContain('knowledgeBaseIds');
  });
});

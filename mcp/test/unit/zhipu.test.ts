import { afterEach, describe, expect, it, vi } from 'vitest';
import { createEmbedClient } from '../../src/zhipu';
import { ZHIPU_AUTH_MESSAGE, ZHIPU_UNAVAILABLE_MESSAGE } from '../../src/errors';

function okPayload(): unknown {
  return { data: [{ embedding: new Array(1024).fill(0.1) }], model: 'embedding-3' };
}

function fetchOk(): ReturnType<typeof Object> {
  return { ok: true, status: 200, json: async () => okPayload() };
}

function fetchStatus(status: number): ReturnType<typeof Object> {
  return { ok: false, status, json: async () => ({}) };
}

describe('智谱向量化错误分类（02·16.4 上游失败表 / 16.7）', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('401/402 → 鉴权失败文案，不重试', async () => {
    for (const status of [401, 402]) {
      const fetchMock = vi.fn().mockResolvedValue(fetchStatus(status));
      vi.stubGlobal('fetch', fetchMock);
      const client = createEmbedClient('k');
      await expect(client.embed('问题')).rejects.toThrow(ZHIPU_AUTH_MESSAGE);
      expect(fetchMock).toHaveBeenCalledTimes(1);
    }
  });

  it('429/5xx/网络错误重试 1 次后仍失败 → 暂不可用文案', async () => {
    for (const status of [429, 500, 503]) {
      const fetchMock = vi.fn().mockResolvedValue(fetchStatus(status));
      vi.stubGlobal('fetch', fetchMock);
      const client = createEmbedClient('k');
      await expect(client.embed('问题')).rejects.toThrow(ZHIPU_UNAVAILABLE_MESSAGE);
      expect(fetchMock).toHaveBeenCalledTimes(2);
    }
  });

  it('维度非 1024 视为上游失败', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
      ok: true,
      status: 200,
      json: async () => ({ data: [{ embedding: [1, 2, 3] }] }),
    }));
    await expect(createEmbedClient('k').embed('问题')).rejects.toThrow(ZHIPU_UNAVAILABLE_MESSAGE);
  });

  it('成功返回 1024 维向量', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(fetchOk()));
    const vector = await createEmbedClient('k').embed('问题');
    expect(vector).toHaveLength(1024);
    expect(vector[0]).toBeCloseTo(0.1);
  });

  it('question 空/超长在边界校验拒绝', async () => {
    const client = createEmbedClient('k');
    await expect(client.embed('')).rejects.toThrow(/1-4000/);
    await expect(client.embed('x'.repeat(4001))).rejects.toThrow(/1-4000/);
  });
});

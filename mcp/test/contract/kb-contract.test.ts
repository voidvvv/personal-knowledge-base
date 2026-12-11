import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { createDbClient, type DbClient } from '../../src/db';
import { listKnowledgeBases, matchCategories, searchChunksInCategories } from '../../src/retrieval';
import { memoStatusOf } from '../../src/mcp-server';
import { assertLocalhostGuard, assertSafeAdminDatabase, createFixtureDatabase, dropFixtureDatabase, expandToVectorLiteral, fixtureDbUrl, loadFixture, testDbUrl } from './fixture-db';

const fixture = loadFixture();
const questionsById = new Map(fixture.questions.map((q) => [q.id, q]));

type QuestionLike = { id: string; text: string; vector: SparseVector };

type SparseVector = import('./fixture-db').SparseVector;
let client: DbClient;

beforeAll(async () => {
  assertLocalhostGuard(testDbUrl());
  await createFixtureDatabase(fixture);
  client = createDbClient(fixtureDbUrl());
});

afterAll(async () => {
  if (client) {
    await client.end();
  }
  await dropFixtureDatabase();
});

/** 快照行结构（与 Java 侧同构；similarity 六位小数口径）。 */
interface SnapshotChunk {
  rank: number;
  similarity: number;
  knowledgeBaseId: string;
  knowledgeBaseName: string;
  documentId: string;
  documentTitle: string;
  headingPath: string;
  content: string;
}

/** 快照场景结构（TS 产出与 Java 产出按此比对）。 */
interface ScenarioSnapshot {
  id: string;
  categoryIds: string[];
  chunks: SnapshotChunk[] | SnapshotChunkWithSource[];
}

function loadCanonicalSnapshot(): unknown {
  const snapshotPath = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'fixtures', 'contract-snapshot.json');
  return JSON.parse(readFileSync(snapshotPath, 'utf8'));
}

function snapshotFor(scenarioId: string, categoryIds: string[], chunks: SnapshotChunk[]) {
  return { id: scenarioId, categoryIds, chunks };
}

/** 快照行结构（s7–s16 用）：多带来源类型与记录时间（18.8 s16“记录时间逐条相同”）。 */
interface SnapshotChunkWithSource extends SnapshotChunk {
  sourceType: string;
  recordedAt: string | null;
}

const ORIGINAL_SCENARIO_IDS = ['s1', 's2', 's3', 's4', 's5', 's6'];

// 夹具条目速写键：documentId + '#' + headingPath（同一文档多切片时靠 headingPath 区分；
// 备忘切片 headingPath 为空串，靠 documentId 区分；M1/M7 内容相同，靠 knowledgeBaseId 兜底）。
const memoDoc = (n: number): string => '44444444-4444-4444-8444-4444444444' + String(n).padStart(2, '0') + '#';
const kb1Chunk = (heading: string): string => '11111111-1111-4111-8111-111111111121#' + heading;

/** s7–s16 的期望（17.6.7 与 18.8 表的“期望”列：返回哪些条、什么顺序）。 */
const EXPECTED_KEYS: Record<string, string[]> = {
  s7: [memoDoc(1)],
  s8: [memoDoc(4)],
  s9: [memoDoc(2), memoDoc(4)],
  s10: [memoDoc(6), memoDoc(5)],
  s11: [memoDoc(9), kb1Chunk('并发/线程池'), kb1Chunk('并发/重复')],
  s12: [memoDoc(9), memoDoc(1)],
  s13: [kb1Chunk('并发/线程池'), kb1Chunk('并发/重复'), memoDoc(9), kb1Chunk('并发/阈值')],
  s14: [memoDoc(1)],
  s15: [memoDoc(1)],
  s16: [memoDoc(9), memoDoc(1), kb1Chunk('并发/线程池'), kb1Chunk('并发/重复')],
  // 日期型时间点场景（2026-12-10 最后一批，s17–s19）：有效期至 15 日的 M10 问「15 日」要返回、
  // 问「16 日」不返回；15 日被取代的 M11 问「15 日」要返回，取代它的新备忘 M12 同查询一起返回
  // （17.6.6 的后果：两条当天都有效，由提示词按时间取舍；并列按记录时间新的在前）。
  s17: [memoDoc(10)],
  s18: [],
  s19: [memoDoc(12), memoDoc(11)],
  // 备忘限额边界上的并列（2026-12-10 评审批次，F2）：M5/M6 对 q8 相似度并列，限额 1，
  // 候选带一个有文档的库让限额生效——留下记录时间新的 M6（窗口排序 similarity DESC,
  // recorded_at DESC, id ASC 把它排在 rank 1）。变异实测：窗口排序丢 recorded_at 时本行失败。
  s20: [memoDoc(6)],
  // 业务有效范围（2026-12-10 评审批次）：M13 记录早于查询范围、范围内仍有效 → 返回；
  // 下界/上界半开区间各一条为空；有效区间与范围完全重合时返回。
  s21: [memoDoc(13)],
  s22: [],
  s23: [memoDoc(13)],
  s24: [],
  // 业务有效范围只有一端（复审阻塞项 3）：开放起点要包含已被取代的 M4；
  // 起点恰好等于 M4.supersededAt、终点恰好等于 M3.validFrom 时按半开区间排除。
  s25: [memoDoc(1), memoDoc(2), memoDoc(4)],
  s26: [memoDoc(1), memoDoc(3)],
  s27: [memoDoc(1), memoDoc(2), memoDoc(4)],
};

/** 断言键：documentId + '#' + headingPath（与 EXPECTED_KEYS 同一算法）。 */
function assertionKey(chunk: import('../../src/retrieval').RetrievedChunk): string {
  return chunk.documentId + '#' + chunk.headingPath;
}

/** 17.6.7 场景五参数 → 检索入参；缺省：文档/备忘阈值 0.5、限额不限、时刻用夹具顶层 defaultAsOf。 */
const DATE_ONLY = /^\d{4}-\d{2}-\d{2}$/;

/**
 * 场景时间点参数 asOf 的「只给日期」写法（YYYY-MM-DD，2026-12-10 最后一批新增）：两侧同一条解析规则——
 * 按北京时间（固定 Asia/Shanghai，UTC+8 无夏令时）换算，asOf 取当天 23:59:59（起算型比较用），
 * asOfDayStart 取当天 00:00:00（终止型比较用）；带时刻或缺省（defaultAsOf 是完整时刻）时两者同值。
 */
function parseScenarioAsOf(raw: string): { asOf: Date; asOfDayStart: Date } {
  if (DATE_ONLY.test(raw)) {
    return {
      asOf: new Date(raw + 'T23:59:59+08:00'),
      asOfDayStart: new Date(raw + 'T00:00:00+08:00'),
    };
  }
  const instant = new Date(raw);
  return { asOf: instant, asOfDayStart: instant };
}

function scenarioSearchParams(scenario: import('./fixture-db').ScenarioFixture) {
  const parsed = parseScenarioAsOf(scenario.asOf ?? fixture.defaultAsOf);
  return {
    categoryIds: scenario.categoryIds,
    queryVector: parseVectorFromLiteral(expandToVectorLiteral(
      questionsById.get(scenario.questionId)!.vector, fixture.vectorDims,
    )),
    candidateLimit: Math.min(10 * scenario.categoryIds.length, 50),
    minSimilarity: 0.5,
    memoMinSimilarity: scenario.memoMinSimilarity ?? 0.5,
    memoMax: scenario.memoMaxInContext && scenario.memoMaxInContext > 0 ? scenario.memoMaxInContext : null,
    asOf: parsed.asOf,
    asOfDayStart: parsed.asOfDayStart,
    rangeFrom: scenario.rangeFrom ? new Date(scenario.rangeFrom) : null,
    rangeUntil: scenario.rangeUntil ? new Date(scenario.rangeUntil) : null,
    validRangeFrom: scenario.validRangeFrom ? new Date(scenario.validRangeFrom) : null,
    validRangeUntil: scenario.validRangeUntil ? new Date(scenario.validRangeUntil) : null,
    historyMode: Boolean(scenario.validRangeFrom || scenario.validRangeUntil),
    topK: 5,
  };
}

/** 原有 6 场景的快照行映射：不带新字段（16.9 快照口径不变）。 */
function toOriginalSnapshotRow(chunk: import('../../src/retrieval').RetrievedChunk): SnapshotChunk {
  return {
    rank: chunk.rank,
    similarity: chunk.similarity,
    knowledgeBaseId: chunk.knowledgeBaseId,
    knowledgeBaseName: chunk.knowledgeBaseName,
    documentId: chunk.documentId,
    documentTitle: chunk.documentTitle,
    headingPath: chunk.headingPath,
    content: chunk.content,
  };
}

function toSnapshotRow(chunk: import('../../src/retrieval').RetrievedChunk): SnapshotChunkWithSource {
  return { ...toOriginalSnapshotRow(chunk), sourceType: chunk.sourceType, recordedAt: chunk.recordedAt };
}

describe('16.9 检索一致性契约（TS 侧直连本地夹具库）', () => {
  it('setup 护栏：连接串 host 必须是本机，管理库必须是本地 postgres', () => {
    expect(() => assertLocalhostGuard('postgres://kb_dev:pw@10.1.2.3:5433/db')).toThrow(/本机/);
    expect(() => assertLocalhostGuard(testDbUrl())).not.toThrow();
    expect(() => assertSafeAdminDatabase('postgres://kb_dev:pw@localhost:5433/knowledge_base_dev'))
      .toThrow(/知识库应用库/);
    expect(() => assertSafeAdminDatabase('postgres://kb_dev:pw@localhost:5433/some_app_db'))
      .toThrow(/postgres/);
    expect(() => assertSafeAdminDatabase(testDbUrl())).not.toThrow();
  });

  it('原有 6 个场景的检索结果逐条不变（16.9 快照回归，17.6.7）', async () => {
    const canonical = process.env.CONTRACT_SNAPSHOT_OUT ? null : loadCanonicalSnapshot() as { scenarios: ScenarioSnapshot[] };
    const produced: ScenarioSnapshot[] = [];
    for (const scenario of fixture.scenarios.filter((s) => ORIGINAL_SCENARIO_IDS.includes(s.id))) {
      const chunks = await searchChunksInCategories(client, scenarioSearchParams(scenario));
      produced.push(snapshotFor(scenario.id, [...scenario.categoryIds], chunks.map(toOriginalSnapshotRow)));
    }
    if (canonical !== null) canonical.scenarios.slice(0, 6).forEach((expected, i) => {
      expect(produced[i]).toEqual(expected);
    });
  });

  it('新场景 s7–s16：按 17.6.7/18.8 的期望断言，结果写进快照文件（18.2/18.8）', async () => {
    const canonical = process.env.CONTRACT_SNAPSHOT_OUT ? null : loadCanonicalSnapshot() as { scenarios: ScenarioSnapshot[] };
    const produced: ScenarioSnapshot[] = [];
    for (const scenario of fixture.scenarios) {
      const chunks = await searchChunksInCategories(client, scenarioSearchParams(scenario));
      const originalShape = snapshotFor(scenario.id, [...scenario.categoryIds], chunks.map(toOriginalSnapshotRow));
      if (ORIGINAL_SCENARIO_IDS.includes(scenario.id)) {
        produced.push(originalShape);
        continue;
      }
      expect(chunks.map(assertionKey)).toEqual(EXPECTED_KEYS[scenario.id] ?? []);
      produced.push({ id: scenario.id, categoryIds: [...scenario.categoryIds], chunks: chunks.map(toSnapshotRow) });
    }
    if (canonical !== null) {
      expect(produced).toEqual(canonical.scenarios);
    }
    const out = process.env.CONTRACT_SNAPSHOT_OUT;
    if (out) {
      writeFileSync(out, JSON.stringify({ generator: 'TS 侧产出（vitest CONTRACT_SNAPSHOT_OUT 重生成）', scenarios: produced }, null, 2) + String.fromCharCode(10));
      console.log('snapshot written to ' + out);
    }
  });

  it('自动匹配（TS 侧）：单库命中/跨库/阈值边缘/必然未匹配', async () => {
    const cases = [
      { id: 'q1', expectKbNames: ['契约夹具-Java并发'] },
      { id: 'q2', expectKbNames: ['契约夹具-数据库'] },
      { id: 'q3', expectKbNames: ['契约夹具-Java并发', '契约夹具-数据库'] },
      { id: 'q4', expectKbNames: ['契约夹具-Java并发', '契约夹具-数据库', '契约夹具-生活'] },
      { id: 'q5', expectKbNames: ['契约夹具-Java并发'] },
      { id: 'q6', expectKbNames: [] },
    ];
    for (const item of cases) {
      const question = questionsById.get(item.id);
      expect(question).toBeDefined();
      const matched = await matchCategories(client, {
        queryVector: parseVectorFromLiteral(expandToVectorLiteral((question as QuestionLike).vector, fixture.vectorDims)),
        topN: 3,
        minSimilarity: 0.5,
      });
      expect(matched.map((m) => m.name)).toEqual(item.expectKbNames);
    }
  });

  it('列出知识库：documentCount 不含备忘，memoCount 单独给（FR-O4 / 18.8 第 12 题）', async () => {
    const summaries = await listKnowledgeBases(client);
    const byName = new Map(summaries.map((summary) => [summary.name, summary]));
    // 夹具（17.6.7）：Java并发 2 文档；数据库 2 文档；生活 2 文档 + M7 一条备忘；
    // 备忘库 0 文档 + 12 条备忘（M7 在生活库里，跟着那个库走）。
    expect(byName.get('契约夹具-Java并发')).toMatchObject({ documentCount: 2, memoCount: 0 });
    expect(byName.get('契约夹具-数据库')).toMatchObject({ documentCount: 2, memoCount: 0 });
    expect(byName.get('契约夹具-生活')).toMatchObject({ documentCount: 2, memoCount: 1 });
    expect(byName.get('契约夹具-备忘')).toMatchObject({ documentCount: 0, memoCount: 12 });
    // 总数口径：6 篇文档 + 13 条备忘，文档数不再被备忘淹没。
    const totals = summaries.reduce((sum, item) => ({
      documents: sum.documents + item.documentCount,
      memos: sum.memos + item.memoCount,
    }), { documents: 0, memos: 0 });
    expect(totals).toEqual({ documents: 6, memos: 13 });
  });

  it('M5 针对用例：s17/s19 日期型 asOf 不误标过期、未被当时未生效的取代标掉（快照不变）', async () => {
    const s17 = fixture.scenarios.find((scenario) => scenario.id === 's17');
    expect(s17).toBeDefined();
    const s17Params = scenarioSearchParams(s17!);
    const s17Chunks = await searchChunksInCategories(client, s17Params);
    const m10 = s17Chunks.find((chunk) => chunk.documentId === '44444444-4444-4444-8444-444444444410');
    expect(m10).toBeDefined();
    // M10 的 validUntil 是 15 日 23:59:59（北京）；日期型 asOf 的终止型比较用 asOfDayStart，
    // 所以返回的这条仍是有效，不能按 asOf（当天 23:59:59）标 EXPIRED。
    expect(memoStatusOf(m10!, s17Params.asOf, s17Params.asOfDayStart)).toBe('VALID');

    const s19 = fixture.scenarios.find((scenario) => scenario.id === 's19');
    expect(s19).toBeDefined();
    const s19Params = scenarioSearchParams(s19!);
    const s19Chunks = await searchChunksInCategories(client, s19Params);
    const m11 = s19Chunks.find((chunk) => chunk.documentId === '44444444-4444-4444-8444-444444444411');
    expect(m11).toBeDefined();
    // M11 的取代发生在 15 日 12:00（北京），晚于日期型 asOfDayStart（15 日 00:00），
    // 查询当下还没被取代；同一条在取代生效之后看才是 SUPERSEDED。
    expect(memoStatusOf(m11!, s19Params.asOf, s19Params.asOfDayStart)).toBe('VALID');
    const beforeSupersede = new Date('2026-12-15T03:59:59Z');
    expect(memoStatusOf(m11!, beforeSupersede, beforeSupersede)).toBe('VALID');
    const afterSupersede = new Date('2026-12-15T04:00:01Z');
    expect(memoStatusOf(m11!, afterSupersede, afterSupersede)).toBe('SUPERSEDED');
  });
});

/** 夹具问题向量：JSON 的稀疏坐标展开后的数值数组（与写入夹具库的字面量同源）。 */
function parseVectorFromLiteral(vectorLiteral: string): number[] {
  return vectorLiteral.slice(1, -1).split(',').map(Number);
}

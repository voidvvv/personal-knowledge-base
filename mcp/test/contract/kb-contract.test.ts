import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { createDbClient, type DbClient } from '../../src/db';
import { matchCategories, searchChunksInCategories } from '../../src/retrieval';
import { assertLocalhostGuard, createFixtureDatabase, dropFixtureDatabase, expandToVectorLiteral, fixtureDbUrl, loadFixture, testDbUrl } from './fixture-db';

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

/** 快照行结构（与 Java 侧 McpContractSnapshotTest 同构；similarity 六位小数口径）。 */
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

function loadCanonicalSnapshot(): unknown {
  const snapshotPath = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'fixtures', 'contract-snapshot.json');
  return JSON.parse(readFileSync(snapshotPath, 'utf8'));
}

function snapshotFor(scenarioId: string, categoryIds: string[], chunks: SnapshotChunk[]) {
  return { id: scenarioId, categoryIds, chunks };
}

describe('16.9 检索一致性契约（TS 侧直连本地夹具库）', () => {
  it('setup 护栏：连接串 host 必须是本机', () => {
    expect(() => assertLocalhostGuard('postgres://kb_dev:pw@10.1.2.3:5433/db')).toThrow(/本机/);
    expect(() => assertLocalhostGuard(testDbUrl())).not.toThrow();
  });

  it('每个夹具场景的检索结果与 Java 侧同构快照一致（16.9 快照对比）', async () => {
    const canonical = process.env.CONTRACT_SNAPSHOT_OUT ? null : loadCanonicalSnapshot();
    const produced = [];
    for (const scenario of fixture.scenarios) {
      const question = questionsById.get(scenario.questionId);
      if (!question) {
        throw new Error('夹具缺少问题 ' + scenario.questionId);
      }
      const vector = expandToVectorLiteral(question.vector, fixture.vectorDims);
      const chunks = await searchChunksInCategories(client, {
        categoryIds: scenario.categoryIds,
        queryVector: parseVectorFromLiteral(vector),
        candidateLimit: Math.min(10 * scenario.categoryIds.length, 50),
        minSimilarity: 0.5,
        topK: 5,
      });
      produced.push(snapshotFor(scenario.id, scenario.categoryIds, chunks));
    }
    if (canonical !== null) {
      expect(produced).toEqual((canonical as { scenarios: unknown[] }).scenarios);
    }
    const out = process.env.CONTRACT_SNAPSHOT_OUT;
    if (out) {
      writeFileSync(out, JSON.stringify({ generator: 'TS 侧产出（node scripts 或 vitest CONTRACT_SNAPSHOT_OUT 重生成）', scenarios: produced }, null, 2) + String.fromCharCode(10));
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
});

/** 夹具问题向量：JSON 的稀疏坐标展开后的数值数组（与写入夹具库的字面量同源）。 */
function parseVectorFromLiteral(vectorLiteral: string): number[] {
  return vectorLiteral.slice(1, -1).split(',').map(Number);
}

// 16.18 契约测试的夹具库（mcp_contract_fixture，随测试创建与删除，不经 workerd）。
// 护栏（16.18）：setup 第一步断言连接串 host 是本机——非 localhost 立即失败，杜绝误配打到 Neon。
import { readFileSync, readdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import pg from 'pg';

export const FIXTURE_DB_NAME = `mcp_contract_fixture_${process.pid}`;

export function testDbUrl(): string {
  return process.env.KB_MCP_TEST_DB_URL ?? 'postgres://kb_dev:kb-dev-v2-local@localhost:5433/postgres';
}

export function assertLocalhostGuard(connectionString: string): void {
  const parsed = new URL(connectionString);
  if (parsed.hostname !== 'localhost' && parsed.hostname !== '127.0.0.1') {
    throw new Error(`契约测试连接串必须指向本机，实际 host=${parsed.hostname}（拒绝连远程库）`);
  }
}

/**
 * 管理连接的安全硬限制（2026-12-11 M5 契约测试批次）：除了 host 必须是本机，
 * 管理库还必须是本地 postgres，不能指向任何应用库（尤其 knowledge_base_dev）——
 * 测试只允许自建/自删 mcp_contract_fixture_<pid>，不读改并行验收库。
 */
export function assertSafeAdminDatabase(connectionString: string): void {
  assertLocalhostGuard(connectionString);
  const database = new URL(connectionString).pathname.replace(/^\//, '');
  if (database === 'knowledge_base' || database === 'knowledge_base_dev'
    || database.startsWith('knowledge_base_dev') || database === 'neondb') {
    throw new Error(`契约测试管理连接不能指向知识库应用库 ${database}；请用本地 postgres 管理库`);
  }
  if (database !== 'postgres') {
    throw new Error(`契约测试管理连接须指向本地 postgres 库，实际 ${database}（拒绝连应用库）`);
  }
}

export function fixturesDir(): string {
  return path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'fixtures');
}

export function loadFixture(): ContractFixture {
  const raw = JSON.parse(readFileSync(path.join(fixturesDir(), 'kb-contract-fixture.json'), 'utf8')) as ContractFixture;
  return raw;
}

export interface ContractFixture {
  version: number;
  vectorDims: number;
  /** 场景未给时间点参数时的判断时刻（17.6.7：结果不依赖跑测试那天的时钟）。 */
  defaultAsOf: string;
  note: string;
  categories: { id: string; name: string; description: string; descVec: SparseVector }[];
  documents: { id: string; categoryId: string; title: string; sourceType?: string; recordedAt: string }[];
  memos: MemoFixture[];
  chunks: ChunkFixture[];
  questions: { id: string; text: string; vector: SparseVector }[];
  scenarios: ScenarioFixture[];
}

export interface MemoFixture {
  id: string;
  documentId: string;
  categoryId: string;
  content: string;
  recordedAt: string;
  validFrom: string | null;
  validUntil: string | null;
  supersededBy: string | null;
  supersededAt: string | null;
  embedding: SparseVector;
}

/** 17.6.7 场景五参数（全部可选）：备忘阈值、备忘限额、时间点、范围起点、范围终点。 */
export interface ScenarioFixture {
  id: string;
  questionId: string;
  categoryIds: string[];
  memoMinSimilarity?: number;
  memoMaxInContext?: number;
  /**
   * 时间点参数：完整时刻（ISO 世界时）或只写日期 YYYY-MM-DD（日期型，2026-12-10 最后一批新增）。
   * 日期型的解析规则两侧一致（见 kb-contract.test.ts 的 parseScenarioAsOf 与 Java 侧 searchScenario）：
   * 按北京时间换算成 asOf=那天 23:59:59、asOfDayStart=那天 00:00:00；带时刻时两者同值。
   */
  asOf?: string;
  rangeFrom?: string;
  rangeUntil?: string;
  /**
   * docs/05 §2.5（评审批次新增）：业务有效范围，左闭右开。只按有效区间求交，
   * 不隐式填充记录时间范围（早于范围录入、范围内仍有效的备忘要能返回）。
   */
  validRangeFrom?: string;
  validRangeUntil?: string;
  /** 场景的注记字段（JSON 无注释语法，以 note 承载；如 s13 复用 q5、s17–s19 的日期型说明）。 */
  note?: string;
}
export interface SparseVector {
  dims: number[];
  values: number[];
}

export interface ChunkFixture {
  id: string;
  documentId: string;
  categoryId: string;
  chunkIndex: number;
  headingPath: string;
  content: string;
  embedding: SparseVector;
}

/** 稀疏坐标 → 1024 维 pgvector 文本字面量（两侧同一算法，值来自同一 JSON）。 */
export function expandToVectorLiteral(spec: SparseVector, dims: number): string {
  const vector: number[] = new Array(dims).fill(0);
  for (let i = 0; i < spec.dims.length; i++) {
    vector[spec.dims[i]] = spec.values[i];
  }
  return '[' + vector.join(',') + ']';
}

async function withAdminClient(work: (client: pg.Client) => Promise<void>): Promise<void> {
  const client = new pg.Client({ connectionString: testDbUrl() });
  await client.connect();
  try {
    await work(client);
  } finally {
    await client.end();
  }
}

/** 建夹具库：DROP IF EXISTS（FORCE）→ CREATE → vector 扩展 → 全部迁移 → 夹具数据。 */
export async function createFixtureDatabase(
  fixture: ContractFixture, dbName = FIXTURE_DB_NAME, targetVersion = Number.POSITIVE_INFINITY,
): Promise<void> {
  assertSafeAdminDatabase(testDbUrl());
  await withAdminClient(async (admin) => {
    await admin.query('DROP DATABASE IF EXISTS ' + dbName + ' WITH (FORCE)');
    await admin.query('CREATE DATABASE ' + dbName);
  });
  const client = new pg.Client({ connectionString: fixtureDbUrl(dbName) });
  await client.connect();
  try {
    await client.query('CREATE EXTENSION IF NOT EXISTS vector');
    await applyMigrations(client, 0, targetVersion);
    await insertFixtureData(client, fixture);
  } finally {
    await client.end();
  }
}

export function fixtureDbUrl(dbName = FIXTURE_DB_NAME): string {
  const url = new URL(testDbUrl());
  url.pathname = '/' + dbName;
  return url.toString();
}

/** 按版本号数值排序，支持从旧版本夹具升级。 */
export async function applyMigrations(client: pg.Client, currentVersion: number, targetVersion: number): Promise<void> {
  const migrationsDir = path.join(fixturesDir(), '..', '..', '..', 'backend', 'src', 'main', 'resources', 'db', 'migration');
  const files = readdirSync(migrationsDir)
    .filter((name) => /^V\d+__.*\.sql$/.test(name)
      && migrationVersion(name) > currentVersion && migrationVersion(name) <= targetVersion)
    .sort((left, right) => migrationVersion(left) - migrationVersion(right));
  let expected = currentVersion + 1;
  for (const name of files) {
    if (migrationVersion(name) !== expected++) throw new Error('迁移版本不连续或重复 ' + name);
    await client.query(readFileSync(path.join(migrationsDir, name), 'utf8'));
  }
}

function migrationVersion(name: string): number {
  return Number(name.slice(1, name.indexOf('__')));
}

async function insertFixtureData(client: pg.Client, fixture: ContractFixture): Promise<void> {
  await client.query('BEGIN');
  try {
    for (const category of fixture.categories) {
      await client.query(
        'INSERT INTO kb_category (id, name, description) VALUES ($1, $2, $3)',
        [category.id, category.name, category.description],
      );
    }
    for (const category of fixture.categories) {
      await client.query(
        'INSERT INTO kb_category_embedding (category_id, embedding, embedding_model) VALUES ($1, CAST($2 AS vector), $3)',
        [category.id, expandToVectorLiteral(category.descVec, fixture.vectorDims), 'contract-fixture'],
      );
    }
    for (const document of fixture.documents) {
      const isMemo = document.sourceType === 'MEMO';
      // 记录时间按夹具写死的值写入（17.6.7：不依赖跑测试那天的时钟）；
      // 备忘文档行不带文件字段（可空列），UPLOAD 保持原约束字段。
      await client.query(
        "INSERT INTO kb_document (id, category_id, source_type, title, status, created_at, file_name, storage_key, content_sha256)"
        + " VALUES ($1, $2, $3, $4, 'READY', $5, $6, $7, $8)",
        [
          document.id,
          document.categoryId,
          isMemo ? 'MEMO' : 'UPLOAD',
          document.title,
          document.recordedAt,
          isMemo ? null : document.id + '.md',
          isMemo ? null : 'contract/' + document.id,
          isMemo ? null : 'contract-fixture',
        ],
      );
    }
    for (const memo of fixture.memos) {
      // 按夹具数组顺序插入：M1 在 M4 之前（M4.superseded_by → M1）、M12 在 M11 之前
      // （M11.superseded_by → M12），满足 kb_memo 的自引用外键。
      await client.query(
        'INSERT INTO kb_memo (document_id, content, valid_from, valid_until, superseded_by, superseded_at)'
        + ' VALUES ($1, $2, $3, $4, $5, $6)',
        [memo.documentId, memo.content, memo.validFrom, memo.validUntil, memo.supersededBy, memo.supersededAt],
      );
    }
    // docs/05 §2.9：夹具文档都是 READY，已发布元数据快照与当前值一致。
    await client.query(`
      UPDATE kb_document d
      SET published_title = d.title, published_version = d.version,
          published_memo_kind = m.kind,
          published_memo_valid_from = m.valid_from,
          published_memo_valid_until = m.valid_until,
          published_memo_occurred_at = m.occurred_at
      FROM kb_memo m WHERE m.document_id = d.id`);
    await client.query(`
      UPDATE kb_document SET published_title = title, published_version = version
      WHERE published_version IS NULL`);
    for (const chunk of fixture.chunks) {
      await client.query(
        'INSERT INTO kb_chunk (id, document_id, category_id, chunk_index, heading_path, content, char_count, embedding, embedding_model) VALUES ($1, $2, $3, $4, $5, $6, $7, CAST($8 AS vector), $9)',
        [chunk.id, chunk.documentId, chunk.categoryId, chunk.chunkIndex, chunk.headingPath, chunk.content, chunk.content.length, expandToVectorLiteral(chunk.embedding, fixture.vectorDims), 'contract-fixture'],
      );
    }
    await client.query('COMMIT');
  } catch (error: unknown) {
    await client.query('ROLLBACK');
    throw error;
  }
}

/** 删夹具库（teardown，16.18：随测试删除）。 */
export async function dropFixtureDatabase(dbName = FIXTURE_DB_NAME): Promise<void> {
  assertSafeAdminDatabase(testDbUrl());
  await withAdminClient(async (admin) => {
    await admin.query('DROP DATABASE IF EXISTS ' + dbName + ' WITH (FORCE)');
  });
}

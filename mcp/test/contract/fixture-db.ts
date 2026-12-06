// 16.18 契约测试的夹具库（mcp_contract_fixture，随测试创建与删除，不经 workerd）。
// 护栏（16.18）：setup 第一步断言连接串 host 是本机——非 localhost 立即失败，杜绝误配打到 Neon。
import { readFileSync, readdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import pg from 'pg';

export const FIXTURE_DB_NAME = 'mcp_contract_fixture';

export function testDbUrl(): string {
  return process.env.KB_MCP_TEST_DB_URL ?? 'postgres://kb_dev:kb-dev-v2-local@localhost:5433/postgres';
}

export function assertLocalhostGuard(connectionString: string): void {
  const parsed = new URL(connectionString);
  if (parsed.hostname !== 'localhost' && parsed.hostname !== '127.0.0.1') {
    throw new Error(`契约测试连接串必须指向本机，实际 host=${parsed.hostname}（拒绝连远程库）`);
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
  note: string;
  categories: { id: string; name: string; description: string; descVec: SparseVector }[];
  documents: { id: string; categoryId: string; title: string }[];
  chunks: ChunkFixture[];
  questions: { id: string; text: string; vector: SparseVector }[];
  scenarios: { id: string; questionId: string; categoryIds: string[] }[];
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

/** 建夹具库：DROP IF EXISTS（FORCE）→ CREATE → vector 扩展 → V1–V6 迁移 → 夹具数据。 */
export async function createFixtureDatabase(fixture: ContractFixture): Promise<void> {
  await withAdminClient(async (admin) => {
    await admin.query('DROP DATABASE IF EXISTS ' + FIXTURE_DB_NAME + ' WITH (FORCE)');
    await admin.query('CREATE DATABASE ' + FIXTURE_DB_NAME);
  });
  const client = new pg.Client({ connectionString: fixtureDbUrl() });
  await client.connect();
  try {
    await client.query('CREATE EXTENSION IF NOT EXISTS vector');
    await applyMigrations(client);
    await insertFixtureData(client, fixture);
  } finally {
    await client.end();
  }
}

export function fixtureDbUrl(): string {
  const url = new URL(testDbUrl());
  url.pathname = '/' + FIXTURE_DB_NAME;
  return url.toString();
}

/** 应用主应用迁移 V1–V6（两侧装同一份迁移，保证表结构完全一致）。 */
async function applyMigrations(client: pg.Client): Promise<void> {
  const migrationsDir = path.join(fixturesDir(), '..', '..', '..', 'backend', 'src', 'main', 'resources', 'db', 'migration');
  const files = readdirSync(migrationsDir).filter((name) => /^V\d+__.*\.sql$/.test(name)).sort();
  for (const name of files) {
    await client.query(readFileSync(path.join(migrationsDir, name), 'utf8'));
  }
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
      await client.query(
        "INSERT INTO kb_document (id, category_id, source_type, title, status, file_name, storage_key, content_sha256)"
        + " VALUES ($1, $2, 'UPLOAD', $3, 'READY', $4, $5, $6)",
        [document.id, document.categoryId, document.title, document.id + '.md', 'contract/' + document.id, 'contract-fixture'],
      );
    }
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
export async function dropFixtureDatabase(): Promise<void> {
  await withAdminClient(async (admin) => {
    await admin.query('DROP DATABASE IF EXISTS ' + FIXTURE_DB_NAME + ' WITH (FORCE)');
  });
}

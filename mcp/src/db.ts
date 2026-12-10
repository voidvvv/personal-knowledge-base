// 数据库访问（02·16.6）：原生驱动 pg，同一 createDbClient 供生产（Hyperdrive 连接串）
// 与契约测试（本地夹具库连接串）走同一代码路径。事务内 SET LOCAL 打包照 16.6：
// BEGIN → SET LOCAL hnsw.ef_search/iterative_scan → 检索 SELECT → COMMIT。
import { Client } from 'pg';

/** pg 查询结果的宽松行形状（各查询再各自收窄）。 */
export type DbRow = Record<string, unknown>;

export interface DbClient {
  query<T = DbRow>(text: string, values?: unknown[]): Promise<T[]>;
  end(): Promise<void>;
}

export function createDbClient(connectionString: string): DbClient {
  const client = new Client({ connectionString });
  let connectPromise: Promise<void> | null = null;
  return {
    async query<T = DbRow>(text: string, values?: unknown[]): Promise<T[]> {
      connectPromise ??= client.connect().then(() => undefined);
      await connectPromise;
      const result = await client.query(text, values);
      return result.rows as T[];
    },
    async end(): Promise<void> {
      connectPromise ??= client.connect().then(() => undefined);
      await connectPromise.catch(() => undefined);
      await client.end();
    },
  };
}

const SET_EF_SEARCH = 'SET LOCAL hnsw.ef_search = 100';
const SET_ITERATIVE_SCAN = 'SET LOCAL hnsw.iterative_scan = strict_order';

/** 16.6：检索一律在事务内执行，SET LOCAL ×2 后跑业务 SQL，出错回滚。
 * docs/05 §2.12：用 REPEATABLE READ 让“切片查询”和“事实查询”读同一个数据库快照，
 * 发布不能卡在两条读之间造成旧切片配新事实；远程向量化在进入本事务之前完成。 */
export async function withRetrievalTransaction<T>(client: DbClient, work: () => Promise<T>): Promise<T> {
  await client.query('BEGIN ISOLATION LEVEL REPEATABLE READ');
  try {
    await client.query(SET_EF_SEARCH);
    await client.query(SET_ITERATIVE_SCAN);
    const result = await work();
    await client.query('COMMIT');
    return result;
  } catch (error: unknown) {
    await client.query('ROLLBACK').catch(() => undefined);
    throw error;
  }
}

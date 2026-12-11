/**
 * E2E 写库探针的安全闸门（不依赖数据库，纯函数）。
 *
 * 背景：`kb-description` 与 `memo-time` 会用 `docker exec psql` 对测试库做探针/写库手术。
 * 这些路径此前默认回退到共享库 `knowledge_base_dev`；一旦漏设 `KB_E2E_DB_NAME`，就会误连
 * 共享验收库。这里要求显式给出专用测试库名，缺失、空白或命中共享库名时**在调用 Docker 之前**
 * 直接抛错，避免默认值把探针带到共享库。
 */

/** 明确禁止 E2E 写库探针连接的共享/验收库名（小写比较）。 */
export const FORBIDDEN_E2E_DB_NAMES: readonly string[] = ['knowledge_base_dev']

export class UnsafeE2eDatabaseError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'UnsafeE2eDatabaseError'
  }
}

/**
 * 校验并返回专用测试库名。必须在任何 `docker`/`psql` 调用之前调用。
 * 不接受缺省值；空白名与共享库名一律拒绝。
 */
export function assertSafeE2eDbName(raw: string | null | undefined): string {
  const name = (raw ?? '').trim()
  if (name === '') {
    throw new UnsafeE2eDatabaseError(
      'KB_E2E_DB_NAME 未设置：E2E 写库探针拒绝在未显式指定专用测试库时运行（不允许回退到共享库）',
    )
  }
  if (FORBIDDEN_E2E_DB_NAMES.includes(name.toLowerCase())) {
    throw new UnsafeE2eDatabaseError(
      `KB_E2E_DB_NAME 指向共享/验收库 ${name}：E2E 写库探针拒绝运行，请使用自建唯一后缀测试库`,
    )
  }
  return name
}

/**
 * 先过安全闸门，再执行真实的 Docker/psql 回调。回调在闸门通过前不会被调用；
 * 供单测用假 runner 证明“拒绝时零 Docker 调用”。
 */
export function runGuardedDbCommand(
  dbName: string | null | undefined,
  run: () => void,
): void {
  assertSafeE2eDbName(dbName)
  run()
}

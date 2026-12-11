import { execFileSync } from 'node:child_process'
import { expect, test } from '@playwright/test'
import { cleanupByPrefix, cleanupCategory, createCategory } from './helpers'
import { assertSafeE2eDbName, runGuardedDbCommand } from './db-guard'

/**
 * 16.10 M1：知识库描述必填与"缺少描述"引导。
 * 数据约定沿用 helpers：用例自建自清（E2E-M1- 前缀），不碰库里已有数据。
 * 无描述的存量库无法经 API 造出（描述已必填），用 docker exec psql 在本地
 * 测试库 kb-dev-v2 里把自建库的描述清空来模拟存量库；容器不可用时用例跳过。
 */
const PREFIX = 'E2E-M1-描述引导'
const CONTAINER = process.env.KB_E2E_DB_CONTAINER ?? 'kb-dev-v2'
// M1 评审（必须改 2）：库名必须显式给出专用测试库；禁止回退到共享库 knowledge_base_dev。
// 探针与"数据手术"共用同一组连接参数（容器名、库名、账号），保证手术目标与后端实际连接的库一致。
// 安全闸门在任何 docker/psql 之前执行；缺失/空白/共享库名会直接抛错，不会先碰 Docker。
const DB_NAME = assertSafeE2eDbName(process.env.KB_E2E_DB_NAME)
const PSQL = ['-U', 'kb_dev', '-d', DB_NAME, '-t', '-A']

/** 把自建库的描述清空（模拟存量无描述库）；容器不可用时抛错，用例跳过。 */
function clearDescription(categoryId: string): void {
  runGuardedDbCommand(DB_NAME, () => {
    execFileSync('docker', [
      'exec', CONTAINER, 'psql', ...PSQL, '-c',
      `UPDATE kb_category SET description = NULL WHERE id = '${categoryId}'`,
    ], { stdio: 'pipe' })
  })
}

/** docker exec 探针：本地测试库容器不可用时整条用例跳过（CI 环境等）。 */
function dbProbe(): boolean {
  try {
    runGuardedDbCommand(DB_NAME, () => {
      execFileSync('docker', ['exec', CONTAINER, 'psql', ...PSQL, '-c', 'SELECT 1'], { stdio: 'pipe' })
    })
    return true
  } catch {
    return false
  }
}

test.skip(!dbProbe(), 'dev-only: 依赖本地测试库容器；KB_E2E_DB_NAME 必须显式指向专用测试库，KB_E2E_DB_CONTAINER 可覆盖，默认 kb-dev-v2')

test('missing-description badge shows, filling description removes it', async ({ page }) => {
  const apiContext = page.request
  await cleanupByPrefix(apiContext, PREFIX)
  const kb = await createCategory(apiContext, PREFIX + '-库', 'e2e 初始描述')
  clearDescription(kb.id)
  await page.goto('/kb')
  const row = page.getByRole('row', { name: new RegExp(PREFIX + '-库') })
  await expect(row).toContainText('缺少描述')
  await row.getByRole('button', { name: /编\s*辑/ }).click()
  const modal = page.locator('.ant-modal:visible')
  await expect(modal.getByText('描述用于 AI 自动匹配知识库，请用一句话说明这个知识库的内容范围')).toBeVisible()

  // 描述留空直接保存：必填校验拦截，接口不被调用
  await modal.getByRole('button', { name: /保\s*存/ }).click()
  await expect(modal.getByText('请输入描述')).toBeVisible()
  // 补填描述并保存：标记消失
  await modal.getByLabel('描述').fill('补填后的描述')
  await modal.getByRole('button', { name: /保\s*存/ }).click()
  await expect(modal).toBeHidden({ timeout: 30000 })
  await expect(row).toContainText('补填后的描述')
  await expect(row).not.toContainText('缺少描述')
  await cleanupCategory(apiContext, kb.id)
})

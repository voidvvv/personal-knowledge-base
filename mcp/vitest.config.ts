import { defineConfig } from 'vitest/config'

// M3 测试分层（02·16.18）：单元测试不连库；契约测试直连 kb-dev-v2 自建夹具库
// mcp_contract_fixture（随测试创建与删除，不经 workerd）。
export default defineConfig({
  test: {
    environment: 'node',
    globals: false,
    include: ['test/unit/**/*.test.ts', 'test/contract/**/*.test.ts'],
    testTimeout: 30000,
  },
})

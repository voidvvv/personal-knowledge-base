import eslint from '@eslint/js'
import globals from 'globals'
import tseslint from 'typescript-eslint'

// MCP 工程静态检查：TS 推荐 + 禁 console（生产代码无 console.log，工程规范）。
export default tseslint.config(
  { ignores: ['node_modules/', '.wrangler/', 'coverage/', 'dist/'] },
  eslint.configs.recommended,
  ...tseslint.configs.recommended,
  {
    rules: {
      'no-console': 'error',
      '@typescript-eslint/no-explicit-any': 'error',
      '@typescript-eslint/no-unused-vars': ['error', { argsIgnorePattern: '^_' }],
    },
  },
  {
    files: ['scripts/**/*.mjs', 'test/**/*.ts'],
    languageOptions: { globals: { ...globals.node } },
    rules: { 'no-console': 'off', 'no-undef': 'off' },
  },
)

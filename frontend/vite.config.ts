import { fileURLToPath, URL } from 'node:url'
import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'
import { devServerPlugin } from './server/dev-remote.ts'

// 端口 5173（技术方案端口约定）；/api 与 /actuator 代理到后端 8080。
// 代理目标可用环境变量 KB_PROXY_TARGET 覆盖（多人同机并行开发时避免打到别人的后端），默认不变。
// dev:remote（--mode remote）：只监听 127.0.0.1:5179，登录会话与远端同域代理由 Vite 服务端
// 中间件承担（server/dev-remote.ts），客户端始终只请求同源 /personal-kb。
// B9：vendor 按包分组拆 chunk（rolldown codeSplitting），消掉 >500 kB 体积警告；
// 路由级拆分已由 router.tsx 的 React.lazy 承担。
const proxyTarget = process.env.KB_PROXY_TARGET ?? 'http://localhost:8080'
const REMOTE_PORT = 5179

export default defineConfig(({ mode }) => {
  const isRemote = mode === 'remote'
  return {
    plugins: [react(), tailwindcss(), devServerPlugin({ remote: isRemote, port: REMOTE_PORT })],
    resolve: { alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) } },
    server: isRemote
      ? {
          host: '127.0.0.1',
          port: REMOTE_PORT,
          strictPort: true,
          cors: false,
          allowedHosts: ['127.0.0.1', 'localhost'],
        }
      : {
          port: 5173,
          proxy: {
            '/api': { target: proxyTarget, changeOrigin: true },
            '/actuator': { target: proxyTarget, changeOrigin: true },
          },
        },
    build: {
      // B9 收尾：路由级拆分后应用代码每页 ≤35 kB；剩余超 500 kB 的只有 antd（626 kB）
      // 与其内部 rc-*（560 kB）两个 UI 组件库 chunk——单包不可再分，gzip 合计约 374 kB，
      // 按评审原文"或评估 chunkSizeWarningLimit"把阈值提到 800 并在此说明。
      chunkSizeWarningLimit: 800,
      rolldownOptions: {
        output: {
          codeSplitting: {
            groups: [
              { name: 'rc-ui', test: /[\\/]node_modules[\\/](rc-|@rc-component|@ctrl|classnames|asyn)[\\/]/ },
              { name: 'antd', test: /[\\/]node_modules[\\/](antd|@ant-design[\\/]icons)[\\/]/ },
              {
                name: 'x-ai',
                test: /[\\/]node_modules[\\/](@ant-design[\\/]x-markdown|marked|dompurify|html-react-parser|katex|react-syntax-highlighter|prismjs|refractor)/,
              },
              {
                name: 'react-vendor',
                test: /[\\/]node_modules[\\/](react|react-dom|react-router|scheduler|@tanstack|zustand|zod|@microsoft[\\/]fetch-event-source|dayjs|clsx)[\\/]/,
              },
            ],
          },
        },
      },
    },
  }
})

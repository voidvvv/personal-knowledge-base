# Astral 验收记录

本地分支 `design/astral` 从 `a921905` 创建。预览沿用工作区的 `node scripts/folio-preview.mjs`，地址为 http://127.0.0.1:5179/ 。该服务禁用代理，仅提供合成样本，写操作受限。正常构建仍调用原有认证、API 和代理。

## 原版组件

- React 19、Tailwind 4 和 Vite、TS 的 `@/` 已就绪。UI SDK core 和 react 均固定为 0.1.0-beta.13。
- [上游源码](https://github.com/bilalgursen/liquid-glass/tree/ce60ac1563d41a28db965233eeb793e6608b7774/src/components/liquid-glass) 与本地 40 个文件 Git tree 均为 `ac593238d42c0c2d84bfa25505f03e3df54825b4`。在仓库根目录运行 `git rev-parse HEAD:frontend/src/components/liquid-glass` 可复核。许可证位于 `src/components/LICENSE`。
- `AppLayout.tsx` 使用 GlassTabs 实现桌面导航和手机底栏。总览的 GlassSearch 以库名和异步标题检索为两层，GlassButton 用于问答、上传、采集及内页创建操作。业务弹层、表单与表格沿用 Ant Design 和原有校验逻辑，使用统一主题。
- 为兼容上游波纹渲染器的参数属性，前端关闭 erasableSyntaxOnly，保留 strict。原版目录排除在 ESLint 和 Prettier 之外，仍由 TypeScript 检查。
- `scripts/halo.mjs` 生成 471214 字节的星环背景。星轨只作装饰。每组最多显示三个实际库，节点直径随文档数增长，点击按 category 筛选。星图和本地库名搜索限前 100 个库，文档标题检索请求 20 条并提供完整列表跳转。

## 验证

- 在合成服务运行时，从 frontend 运行 `node scripts/astral-review.mjs final` 可重新生成主流程截图。首轮发现 390px 画布溢出，修正容器后第二轮和终审四档宽度均与页面滚动宽度一致。
- Playwright 无头 Chromium 允许 SwiftShader。1440、390、768 首屏分别记录 171、185、173 次 WebGL2 drawArrays / drawElements 调用，随后 600ms 均无新增绘制。320 强制禁用 WebGL2，绘制次数为零，原版降级下仍可搜索和按库钻取。这是一次采样，不代表硬件帧率。
- 终审截图位于 `%TEMP%/astral-final/`。除各宽度 home、search、docs、kb、memos、chat、mcp 外，另测桌面和手机明亮切换、上传弹层、备忘文本输入与拦截会话后的登录页。未使用真实账号，未验证真实写入、设备软键盘、生产环境、数据库 E2E 或所有弹层组合。
- pnpm typecheck、lint、build 通过。Vitest 76 个测试文件、607 项全部通过。在 jsdom 中提示 canvas 不可用，图形部分单独在浏览器验收。

/**
 * 界面文案集中地（12.3）：组件从这里取文案，不散落硬编码。
 */
export const MESSAGES = {
  appTitle: '个人知识库',
  layout: {
    toggleSidebar: '折叠侧边栏',
  },
  nav: {
    overview: '总览',
    kb: '知识库',
    documents: '文档管理',
    chat: '知识库测试',
  },
  pages: {
    overview: '总览',
    kb: '知识库管理',
    documents: '文档管理',
    chat: '知识库测试',
    notFound: '页面不存在',
  },
  placeholders: {
    overview: '总览内容在后续里程碑实现（统计卡片、最近文档、快捷入口）。',
    kb: '知识库管理在 M1 实现（列表 + 行内操作 + 新建/编辑弹窗）。',
    documents: '文档管理在 M2 实现（上传弹窗、网页采集弹窗、文档详情抽屉）。',
    chat: '知识库测试在 M4 实现（流式对话与引用）。',
    notFound: '请从左侧导航返回。',
  },
  dev: {
    styles: '样式对照页（仅开发环境）',
  },
} as const

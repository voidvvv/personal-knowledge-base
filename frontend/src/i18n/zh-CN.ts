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
    documents: '文档管理在 M2 实现（上传弹窗、网页采集弹窗、文档详情抽屉）。',
    chat: '知识库测试在 M4 实现（12.5.3）。',
    notFound: '请从左侧导航返回。',
  },
  common: {
    cancel: '取消',
  },
  kb: {
    newButton: '新建知识库',
    searchPlaceholder: '按名称搜索',
    columns: {
      name: '名称',
      description: '描述',
      documentCount: '文档数',
      createdAt: '创建时间',
      actions: '操作',
    },
    editAction: '编辑',
    deleteAction: '删除',
    emptyGuide: '还没有知识库，点击右上角"新建知识库"',
    fieldName: '名称',
    fieldDescription: '描述',
    nameRequired: '请输入名称',
    nameMax: '名称最长 50 个字符',
    descriptionMax: '描述最长 200 个字符',
    modalCreateTitle: '新建知识库',
    modalEditTitle: '编辑知识库',
    modalOk: '保存',
    deleteConfirmTitlePrefix: '删除',
    deleteEmptyConfirm: '删除后不可恢复，确认删除？',
    forceDeleteTitle: '知识库非空',
    forceDeleteContent: '确认后将连同这些文档、切片与会话一起删除。',
    deleteOk: '确认删除',
    forceDeleteOk: '确认删除全部内容',
    savedMessage: '已保存',
    deletedMessage: '已删除',
    saveFailed: '保存失败',
    deleteFailed: '删除失败',
    selectorPlaceholder: '选择知识库',
    selectorEmpty: '暂无知识库，请先到知识库页创建',
  },
  dev: {
    styles: '样式对照页（仅开发环境）',
  },
} as const

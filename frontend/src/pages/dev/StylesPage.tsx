import { Button, Card, Input, Tag, Typography } from 'antd'
import { DESIGN_TOKENS } from '@/styles/tokens'
import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 样式对照页（9.6，仅开发环境）。
 */
export default function StylesPage() {
  return (
    <div className="space-y-4">
      <Typography.Title level={1}>{MESSAGES.dev.styles}</Typography.Title>
      <Card title="antd 组件">
        <div className="flex flex-wrap items-center gap-2">
          <Button type="primary">主按钮</Button>
          <Button>次按钮</Button>
          <Input placeholder="输入框" style={{ maxWidth: 240 }} />
          <Tag color="processing">处理中</Tag>
          <Tag color="success">完成</Tag>
          <Tag color="error">失败</Tag>
        </div>
      </Card>

      <Card title="Tailwind 工具类">
        <div className="rounded-[10px] border border-solid p-4"
             style={{ borderColor: 'var(--kb-color-divider)' }}>
          <p className="text-base font-medium">标题文本（Tailwind + CSS 变量）</p>
          <p className="mt-1 text-sm text-[var(--kb-color-text-secondary)]">
            次要文本：间距、圆角、颜色都走设计变量。
          </p>
        </div>
      </Card>
      <Card title="设计变量">
        <pre className="text-xs">{JSON.stringify(DESIGN_TOKENS, null, 2)}</pre>
      </Card>
    </div>
  )
}

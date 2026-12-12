import { Result, Button } from 'antd'
import { useNavigate } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'

/** 404 页。 */
export default function NotFoundPage() {
  const navigate = useNavigate()
  return (
    <Result
      icon={<img width="60" style={{margin:"auto",borderRadius:12}} src="/icon-192.png" alt="" />}
      title="404"
      subTitle={MESSAGES.pages.notFound + '，' + MESSAGES.placeholders.notFound}
      extra={
        <Button type="primary" onClick={() => navigate('/')}>
          返回总览
        </Button>
      }
    />
  )
}

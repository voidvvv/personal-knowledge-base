import { App, Button, Modal, Space, Typography, Upload } from 'antd'
import { InboxOutlined } from '@/shared/icons'
import { useCallback, useRef, useState } from 'react'
import { CategorySingleSelect } from '@/features/category/components/CategorySingleSelect'
import { MESSAGES } from '@/i18n/zh-CN'
import { SoftBadge } from '@/shared/components/SoftBadge'
import { generateId } from '@/shared/id/generateId'
import { uploadDocuments } from '../api'

/** 上传白名单与上限（8.1 与需求文档 FR-B1/B3）。 */
export const SUPPORTED_EXTENSIONS = ['txt', 'md', 'pdf', 'docx', 'xlsx', 'xls', 'csv']
export const MAX_FILE_BYTES = 20 * 1024 * 1024
export const MAX_FILES_PER_REQUEST = 5

type FileState = 'ok' | 'unsupported' | 'tooLarge' | 'empty'

export interface FileEntry {
  /** 弹窗内的唯一序号：同名同大小文件选两次也有稳定且不同的 React key（B4）。 */
  id: string
  file: File
  result?: Awaited<ReturnType<typeof uploadDocuments>>['results'][number]
  uploadId: string
  requestId?: string
  state: FileState
}

/** 客户端即时校验：扩展名白名单、空文件、20MB 上限。 */
export function checkFile(name: string, size: number): FileState {
  const dot = name.lastIndexOf('.')
  const ext = dot > 0 ? name.slice(dot + 1).toLowerCase() : ''
  if (!SUPPORTED_EXTENSIONS.includes(ext)) {
    return 'unsupported'
  }
  if (size === 0) {
    return 'empty'
  }
  if (size > MAX_FILE_BYTES) {
    return 'tooLarge'
  }
  return 'ok'
}

function stateText(state: FileState): string {
  if (state === 'unsupported') {
    return MESSAGES.documents.uploadUnsupportedType
  }
  if (state === 'tooLarge') {
    return MESSAGES.documents.uploadTooLarge
  }
  if (state === 'empty') {
    return MESSAGES.documents.uploadEmpty
  }
  return '可上传'
}

export function UploadModal({ open, defaultCategoryId, onClose, onUploaded }: {
  open: boolean
  defaultCategoryId?: string
  onClose: () => void
  onUploaded?: () => void
}) {
  const { message } = App.useApp()
  const [categoryId, setCategoryId] = useState<string | undefined>(defaultCategoryId)
  const [entries, setEntries] = useState<FileEntry[]>([])
  const [uploading, setUploading] = useState(false)
  const idRef = useRef(0)
  const okEntries = entries.filter((entry) => entry.state === 'ok' && !entry.result?.accepted && !entry.result?.copyBaseline)
  const acceptedFiles = okEntries.map((entry) => entry.file)

  const addFiles = useCallback((incoming: File[]) => {
    const additions = incoming.map((file) => {
      idRef.current += 1
      return { id: String(idRef.current), uploadId: generateId(), file, state: checkFile(file.name, file.size) }
    })
    setEntries((current) => [...current, ...additions])
  }, [])

  const removeEntry = useCallback((target: FileEntry) => {
    setEntries((current) => current.filter((entry) => entry !== target))
  }, [])

  const close = useCallback(() => {
    setEntries([])
    onClose()
  }, [onClose])

  const submit = useCallback(async () => {
    if (!categoryId) {
      message.warning(MESSAGES.documents.uploadCategoryRequired)
      return
    }
    if (acceptedFiles.length === 0) {
      return
    }
    setUploading(true)
    try {
      let review = entries.some((entry) => entry.result?.copyBaseline)
      for (let start = 0; start < acceptedFiles.length; start += MAX_FILES_PER_REQUEST) {
        const batch = acceptedFiles.slice(start, start + MAX_FILES_PER_REQUEST)
        const results = await uploadDocuments(categoryId, batch, okEntries.slice(start, start + batch.length).map((entry) => entry.uploadId))
        const updates = new Map(okEntries.slice(start, start + batch.length).map((entry, i) => [
          entry.id, { result: results.results[i], requestId: generateId() },
        ]))
        setEntries((current) => current.map((entry) => ({ ...entry, ...updates.get(entry.id) })))
        review ||= results.results.some((item) => !item.accepted || item.unchanged)
      }
      if (review) {
        message.info('请查看每个文件的处理结果')
      } else {
        message.success(MESSAGES.documents.uploadQueuedMessage)
      }
      onUploaded?.()
      if (!review) close()
    } catch (error) {
      message.error(error instanceof Error ? error.message : '上传失败')
    } finally {
      setUploading(false)
    }
  }, [categoryId, acceptedFiles, entries, okEntries, message, close, onUploaded])

  const keepCopy = async (entry: FileEntry) => {
    if (!categoryId || !entry.requestId || !entry.result?.copyBaseline) return
    setUploading(true)
    try {
      const { results } = await uploadDocuments(categoryId, [entry.file], {
        requestId: entry.requestId, baseline: entry.result.copyBaseline,
      })
      setEntries((current) => current.map((item) => item.id === entry.id ? { ...item, result: results[0] } : item))
      if (results[0]?.accepted) onUploaded?.()
    } catch (error) {
      message.error(error instanceof Error ? error.message : '上传失败，请重试')
    } finally {
      setUploading(false)
    }
  }

  return (
    <Modal
      title={MESSAGES.documents.uploadModalTitle}
      open={open}
      onCancel={uploading ? undefined : close}
      closable={!uploading}
      footer={null}
      destroyOnHidden
    >
      <Space orientation='vertical' style={{ width: '100%' }} size='middle'>
        <CategorySingleSelect value={categoryId} disabled={uploading || entries.some((entry) => entry.result)}
          onChange={setCategoryId} />
        <Upload.Dragger
          disabled={uploading}
          multiple
          showUploadList={false}
          beforeUpload={(file) => {
            if (file instanceof File) {
              addFiles([file])
            }
            return false
          }}
        >
          <p className='ant-upload-drag-icon'><InboxOutlined /></p>
          <p className='ant-upload-text'>{MESSAGES.documents.uploadDragHint}</p>
          <p className='ant-upload-text-hint'>{MESSAGES.documents.uploadFormatHint}</p>
        </Upload.Dragger>
        {entries.map((entry) => (
          <Space key={entry.id} wrap style={{ maxWidth: '100%', overflowWrap: 'anywhere' }}>
            <Typography.Text>{entry.file.name}</Typography.Text>
            {entry.result ? (
              <Space orientation="vertical">
                <Typography.Text>{entry.result.message ?? (entry.result.accepted ? '已受理' : '上传失败')}</Typography.Text>
                {entry.result.matches?.map((match) => (
                  <div key={match.id}>
                    <a href={`/documents?documentId=${match.id}`} target="_blank" rel="noreferrer">{match.fileName}</a>
                    <div>{match.fileSize} 字节 · {match.status} · {match.createdAt && new Date(match.createdAt).toLocaleString()}</div>
                    <div>关联 Wiki 页面（含历史） {match.wikiPages ?? '未知'}</div>
                    <div>ID {match.id}</div>
                    <div>SHA-256 {match.digest ?? '未知'}</div>
                  </div>
                ))}
                {entry.result.copyBaseline && (
                  <>
                    <Typography.Text>独立保留后，两份文件均可被检索。</Typography.Text>
                    <Button disabled={uploading} onClick={() => void keepCopy(entry)}>保留为独立文档</Button>
                  </>
                )}
              </Space>
            ) : <SoftBadge tone={entry.state === 'ok' ? 'success' : 'danger'} text={stateText(entry.state)} />}
            <Button size='small' disabled={uploading} onClick={() => removeEntry(entry)}>
              {entry.result?.copyBaseline ? '跳过' : entry.result?.accepted ? '完成' : MESSAGES.common.cancel}
            </Button>
          </Space>
        ))}
        <Button type='primary' loading={uploading} disabled={acceptedFiles.length === 0} onClick={() => void submit()}>
          {MESSAGES.documents.uploadSubmit}
        </Button>
      </Space>
    </Modal>
  )
}

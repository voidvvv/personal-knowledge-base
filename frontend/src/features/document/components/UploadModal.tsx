import { App, Button, Modal, Space, Typography, Upload } from 'antd'
import { InboxOutlined } from '@ant-design/icons'
import { useCallback, useRef, useState } from 'react'
import { CategorySingleSelect } from '@/features/category/components/CategorySingleSelect'
import { MESSAGES } from '@/i18n/zh-CN'
import { SoftBadge } from '@/shared/components/SoftBadge'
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
  const okEntries = entries.filter((entry) => entry.state === 'ok')
  const acceptedFiles = okEntries.map((entry) => entry.file)

  const addFiles = useCallback((incoming: File[]) => {
    const additions = incoming.map((file) => {
      idRef.current += 1
      return { id: String(idRef.current), file, state: checkFile(file.name, file.size) }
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
      let rejected = 0
      for (let start = 0; start < acceptedFiles.length; start += MAX_FILES_PER_REQUEST) {
        const batch = acceptedFiles.slice(start, start + MAX_FILES_PER_REQUEST)
        const results = await uploadDocuments(categoryId, batch)
        rejected += results.results.filter((item) => !item.accepted).length
      }
      if (rejected > 0) {
        message.warning(MESSAGES.documents.uploadPartialMessage)
      } else {
        message.success(MESSAGES.documents.uploadQueuedMessage)
      }
      onUploaded?.()
      close()
    } catch (error) {
      message.error(error instanceof Error ? error.message : '上传失败')
    } finally {
      setUploading(false)
    }
  }, [categoryId, acceptedFiles, message, close, onUploaded])

  return (
    <Modal
      title={MESSAGES.documents.uploadModalTitle}
      open={open}
      onCancel={close}
      footer={null}
      destroyOnHidden
    >
      <Space orientation='vertical' style={{ width: '100%' }} size='middle'>
        <CategorySingleSelect value={categoryId} onChange={(next) => setCategoryId(next)} />
        <Upload.Dragger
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
          <Space key={entry.id} align='center'>
            <Typography.Text>{entry.file.name}</Typography.Text>
            <SoftBadge tone={entry.state === 'ok' ? 'success' : 'danger'} text={stateText(entry.state)} />
            <Button size='small' onClick={() => removeEntry(entry)}>{MESSAGES.common.cancel}</Button>
          </Space>
        ))}
        <Button type='primary' loading={uploading} disabled={acceptedFiles.length === 0} onClick={() => void submit()}>
          {MESSAGES.documents.uploadSubmit}
        </Button>
      </Space>
    </Modal>
  )
}

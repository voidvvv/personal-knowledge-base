import { App, Form, Input, Modal, Typography } from 'antd'
import { useEffect } from 'react'
import { ApiError } from '@/shared/api/client'
import { MESSAGES } from '@/i18n/zh-CN'
import { useCreateCategory, useUpdateCategory } from '../hooks'
import type { CategoryInput, CategoryUpdateInput } from '../api'
import type { Category } from '@/shared/api/schemas'
import type { FormInstance } from 'antd'

/**
 * 把后端错误映射到表单字段（9.3：重名等错误内联展示，不用警告弹窗）。
 * 返回 true 表示已处理；false 表示调用方需要自行提示。
 */
export function applyApiErrorToForm(error: unknown, form: FormInstance): boolean {
  if (error instanceof ApiError && error.code === 'CATEGORY_NAME_DUPLICATE') {
    form.setFields([{ name: 'name', errors: [error.message] }])
    return true
  }
  if (error instanceof ApiError && error.details !== null && error.details.length > 0) {
    form.setFields(error.details.map((detail) => ({ name: detail.field, errors: [detail.message] })))
    return true
  }
  return false
}

/**
 * 9.3 新建与编辑弹窗：名称、描述两个字段；重名等后端错误内联展示在对应字段下。
 */
export function CategoryFormModal(props: {
  open: boolean
  initial: Category | null
  onClose: () => void
}) {
  const { message } = App.useApp()
  const [form] = Form.useForm<CategoryInput & { version?: number }>()
  const createMutation = useCreateCategory()
  const updateMutation = useUpdateCategory()

  useEffect(() => {
    if (props.open) {
      form.setFieldsValue({
        name: props.initial?.name ?? '',
        description: props.initial?.description ?? '',
      })
    }
  }, [props.open, props.initial, form])

  const isEdit = props.initial !== null
  const isPending = createMutation.isPending || updateMutation.isPending

  const handleSubmit = async (values: CategoryInput) => {
    try {
      if (isEdit && props.initial) {
        const input: CategoryUpdateInput = {
          name: values.name,
          description: values.description || null,
          version: props.initial.version,
        }
        await updateMutation.mutateAsync({ id: props.initial.id, input })
        message.success(MESSAGES.kb.savedMessage)
      } else {
        await createMutation.mutateAsync({ name: values.name, description: values.description || null })
        message.success(MESSAGES.kb.savedMessage)
      }
      form.resetFields()
      props.onClose()
    } catch (error) {
      if (!applyApiErrorToForm(error, form)) {
        message.error(error instanceof Error ? error.message : MESSAGES.kb.saveFailed)
      }
    }
  }

  return (
    <Modal
      title={isEdit ? MESSAGES.kb.modalEditTitle : MESSAGES.kb.modalCreateTitle}
      open={props.open}
      onCancel={props.onClose}
      onOk={() => form.submit()}
      confirmLoading={isPending}
      okText={MESSAGES.kb.modalOk}
      cancelText={MESSAGES.common.cancel}
      destroyOnHidden
    >
      <Form form={form} layout='vertical' onFinish={(values) => void handleSubmit(values)}>
        <Form.Item
          name='name'
          label={MESSAGES.kb.fieldName}
          rules={[
            { required: true, whitespace: true, message: MESSAGES.kb.nameRequired },
            { max: 50, message: MESSAGES.kb.nameMax },
          ]}
        >
          <Input />
        </Form.Item>
        <Typography.Text type='secondary' style={{ display: 'block', margin: '4px 0 0' }}>
          {MESSAGES.kb.descriptionGuide}
        </Typography.Text>
        <Form.Item
          name='description'
          label={MESSAGES.kb.fieldDescription}
          rules={[
            { required: true, whitespace: true, message: MESSAGES.kb.descriptionRequired },
            { max: 200, message: MESSAGES.kb.descriptionMax },
          ]}
        >
          <Input.TextArea rows={3} />
        </Form.Item>
      </Form>
    </Modal>
  )
}

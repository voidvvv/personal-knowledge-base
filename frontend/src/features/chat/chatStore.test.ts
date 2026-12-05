import { beforeEach, describe, expect, it } from 'vitest'
import { useChatStore } from './chatStore'

/** chatStore：消息追加、流式状态、引用来源、错误与重置（不可变更新）。 */
describe('chatStore', () => {
  beforeEach(() => {
    useChatStore.getState().reset()
  })

  it('appendUserMessage_appendsAndEntersStreaming', () => {
    useChatStore.getState().appendUserMessage('第一问')
    const state = useChatStore.getState()
    expect(state.messages).toHaveLength(1)
    expect(state.messages[0]?.role).toBe('USER')
    expect(state.isStreaming).toBe(true)
  })

  it('beginAssistant_appendDelta_finishAssistant_updatesStreamingMessage', () => {
    const s = useChatStore.getState()
    s.beginAssistant('a-1')
    s.appendDelta('a-1', '回答第一')
    s.appendDelta('a-1', '段')
    s.finishAssistant('a-1', { promptTokens: 10, completionTokens: 5 })
    const state = useChatStore.getState()
    expect(state.isStreaming).toBe(false)
    const assistant = state.messages.find((m) => m.id === 'a-1')
    expect(assistant?.content).toBe('回答第一段')
    expect(assistant?.status).toBe('COMPLETE')
    expect(assistant?.usage?.completionTokens).toBe(5)
  })

  it('setSources_attachesCitationsToLastAssistantMessage', () => {
    const s = useChatStore.getState()
    s.beginAssistant('a-2')
    s.setSources([
      { rank: 1, chunkId: 'c-1', documentId: 'd-1', documentTitle: '入职指南', chunkIndex: 0, content: '内容', similarity: 0.9 },
    ])
    const state = useChatStore.getState()
    expect(state.messages[0]?.citations).toHaveLength(1)
    expect(state.messages[0]?.citations[0]?.documentTitle).toBe('入职指南')
  })

  it('failAssistant_setsErrorStatus', () => {
    const s = useChatStore.getState()
    s.beginAssistant('a-3')
    s.failAssistant('a-3', '对话模型服务暂时不可用')
    const state = useChatStore.getState()
    const assistant = state.messages.find((m) => m.id === 'a-3')
    expect(assistant?.status).toBe('ERROR')
    expect(assistant?.errorMessage).toBe('对话模型服务暂时不可用')
  })

  it('reset_clearsSessionAndMessages', () => {
    const s = useChatStore.getState()
    s.appendUserMessage('问题')
    s.reset()
    const state = useChatStore.getState()
    expect(state.sessionId).toBeNull()
    expect(state.messages).toHaveLength(0)
    expect(state.isStreaming).toBe(false)
  })
})

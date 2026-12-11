import { create } from 'zustand'
import { generateId } from '@/shared/id/generateId'
import type { ChatCitation, ChatTimeFilter, ChatUsage } from '@/shared/sse/useChatStream'

/**
 * 9.4 界面状态（不持久化，刷新即丢——FR-E6）：当前会话 ID、消息列表、
 * 流式状态与当前回答的引用来源。更新永远用新对象替换（12.1 不可变）。
 * 17.6.6：助手消息带 timeFilter（sources 事件的可选字段），引用面板据此显示「已按时间筛选」。
 */
export interface ChatMessageView {
  id: string
  role: 'USER' | 'ASSISTANT'
  content: string
  status: 'STREAMING' | 'COMPLETE' | 'ERROR'
  errorMessage: string | null
  usage: ChatUsage | null
  citations: readonly ChatCitation[]
  timeFilter: ChatTimeFilter | null
}

interface ChatState {
  sessionId: string | null
  messages: readonly ChatMessageView[]
  isStreaming: boolean
  /** 当前流式回答的引用来源（sources 事件），随回答一起保存到 citations。 */
  error: string | null
  startSession: (sessionId: string) => void
  appendUserMessage: (content: string) => void
  beginAssistant: (id: string) => void
  appendDelta: (id: string, text: string) => void
  setSources: (citations: readonly ChatCitation[], timeFilter: ChatTimeFilter | null) => void
  finishAssistant: (id: string, usage: ChatUsage | null) => void
  failAssistant: (id: string, message: string) => void
  setError: (message: string | null) => void
  reset: () => void
}

/**
 * 当前气泡：最后一条 STREAMING 的助手消息（7.7 的 delta/done/error 都面向当前气泡）。
 * 返回下标，没有时返回 -1。
 */
function lastStreamingIndex(messages: readonly ChatMessageView[]): number {
  for (let i = messages.length - 1; 0 <= i; i -= 1) {
    const message = messages[i]
    if (message.role === 'ASSISTANT' && message.status === 'STREAMING') {
      return i
    }
  }
  return -1
}

/** 用新数组替换第 i 条消息（12.1 不可变更新，不改动原数组）。 */
function replaceAt(messages: readonly ChatMessageView[], index: number, next: ChatMessageView): ChatMessageView[] {
  return [...messages.slice(0, index), next, ...messages.slice(index + 1)]
}

const initialState = {
  sessionId: null,
  messages: [] as readonly ChatMessageView[],
  isStreaming: false,
  error: null,
}

export const useChatStore = create<ChatState>((set) => ({
  ...initialState,
  startSession: (sessionId) => set((s) => ({ ...s, sessionId })),
  appendUserMessage: (content) => set((s) => ({
    ...s,
    messages: [...s.messages, {
      id: generateId(),
      role: "USER" as const,
      content,
      status: "COMPLETE" as const,
      errorMessage: null,
      usage: null,
      citations: [],
      timeFilter: null,
    }],
    isStreaming: true,
  })),
  beginAssistant: (id) => set((s) => ({
    ...s,
    messages: [...s.messages, {
      id,
      role: "ASSISTANT" as const,
      content: "",
      status: "STREAMING" as const,
      errorMessage: null,
      usage: null,
      citations: [],
      timeFilter: null,
    }],
  })),
  appendDelta: (id, text) => set((s) => {
    // 按 id 命中：本地占位 id，或首个 delta 已过继的服务端 messageId
    const byId = s.messages.findIndex((m) => m.id === id)
    if (byId !== -1) {
      return {
        ...s,
        messages: replaceAt(s.messages, byId, { ...s.messages[byId], content: s.messages[byId].content + text }),
      }
    }
    // 未命中：delta 事件带的是服务端 messageId，与本地占位 id 不一致（7.7 未定义对应关系，
    // 采取的做法记入 docs/04 第十四章）——把服务端 id 过继给当前气泡，正文落在气泡上。
    const streaming = lastStreamingIndex(s.messages)
    if (streaming === -1) {
      return s
    }
    const last = s.messages[streaming]
    return {
      ...s,
      messages: replaceAt(s.messages, streaming, { ...last, id, content: last.content + text }),
    }
  }),
  setSources: (citations, timeFilter) => set((s) => {
    const last = s.messages[s.messages.length - 1];
    if (last === undefined || last.role !== "ASSISTANT") {
      return s;
    }
    return {
      ...s,
      messages: [
        ...s.messages.slice(0, -1),
        { ...last, citations, timeFilter },
      ],
    }
  }),
  finishAssistant: (id, usage) => set((s) => {
    const byId = s.messages.findIndex((m) => m.id === id)
    if (byId !== -1) {
      return {
        ...s,
        isStreaming: false,
        messages: replaceAt(s.messages, byId, { ...s.messages[byId], status: "COMPLETE" as const, usage }),
      }
    }
    // done 事件只带服务端 messageId（本地占位 id 对不上，或没有 delta、只有 done）：
    // 完成当前气泡，不改动它的 id（delta 已过继的服务端 id 不回退）。
    const streaming = lastStreamingIndex(s.messages)
    if (streaming === -1) {
      return { ...s, isStreaming: false }
    }
    return {
      ...s,
      isStreaming: false,
      messages: replaceAt(s.messages, streaming, { ...s.messages[streaming], status: "COMPLETE" as const, usage }),
    }
  }),
  failAssistant: (id, message) => set((s) => {
    const byId = s.messages.findIndex((m) => m.id === id)
    if (byId !== -1) {
      return {
        ...s,
        isStreaming: false,
        messages: replaceAt(s.messages, byId, { ...s.messages[byId], status: "ERROR" as const, errorMessage: message }),
      }
    }
    // error 事件不带 messageId（7.7）：失败落到当前气泡，不改动其 id。
    const streaming = lastStreamingIndex(s.messages)
    if (streaming === -1) {
      return { ...s, isStreaming: false }
    }
    return {
      ...s,
      isStreaming: false,
      messages: replaceAt(s.messages, streaming, { ...s.messages[streaming], status: "ERROR" as const, errorMessage: message }),
    }
  }),
  setError: (message) => set((s) => ({ ...s, error: message })),
  reset: () => set(() => ({ ...initialState, messages: [] as readonly ChatMessageView[] })),
}))

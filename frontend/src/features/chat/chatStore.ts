import { create } from 'zustand'
import type { ChatCitation, ChatUsage } from '@/shared/sse/useChatStream'

/**
 * 9.4 界面状态（不持久化，刷新即丢——FR-E6）：当前会话 ID、消息列表、
 * 流式状态与当前回答的引用来源。更新永远用新对象替换（12.1 不可变）。
 */
export interface ChatMessageView {
  id: string
  role: 'USER' | 'ASSISTANT'
  content: string
  status: 'STREAMING' | 'COMPLETE' | 'ERROR'
  errorMessage: string | null
  usage: ChatUsage | null
  citations: readonly ChatCitation[]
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
  setSources: (citations: readonly ChatCitation[]) => void
  finishAssistant: (id: string, usage: ChatUsage | null) => void
  failAssistant: (id: string, message: string) => void
  setError: (message: string | null) => void
  reset: () => void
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
      id: crypto.randomUUID(),
      role: "USER" as const,
      content,
      status: "COMPLETE" as const,
      errorMessage: null,
      usage: null,
      citations: [],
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
    }],
  })),
  appendDelta: (id, text) => set((s) => ({
    ...s,
    messages: s.messages.map((m) => m.id === id ? { ...m, content: m.content + text } : m),
  })),
  setSources: (citations) => set((s) => {
    const last = s.messages[s.messages.length - 1];
    if (last === undefined || last.role !== "ASSISTANT") {
      return s;
    }
    return {
      ...s,
      messages: [
        ...s.messages.slice(0, -1),
        { ...last, citations },
      ],
    }
  }),
  finishAssistant: (id, usage) => set((s) => ({
    ...s,
    isStreaming: false,
    messages: s.messages.map((m) => m.id === id ? { ...m, status: "COMPLETE" as const, usage } : m),
  })),
  failAssistant: (id, message) => set((s) => ({
    ...s,
    isStreaming: false,
    messages: s.messages.map((m) => m.id === id
      ? { ...m, status: "ERROR" as const, errorMessage: message }
      : m),
  })),
  setError: (message) => set((s) => ({ ...s, error: message })),
  reset: () => set(() => ({ ...initialState, messages: [] as readonly ChatMessageView[] })),
}))

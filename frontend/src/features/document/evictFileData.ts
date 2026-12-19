import type { QueryClient } from '@tanstack/react-query'
import { useChatStore } from '@/features/chat/chatStore'

// A category deletion can cover unseen documents. Vectors and Wiki results have no document in their keys.
export function evictFileData(client: QueryClient, documentId?: string) {
  const chat = useChatStore.getState()
  if (chat.messages.some(message => message.citations.some(item => !documentId || item.documentId === documentId))) {
    chat.reset()
    chat.setError('文件来源已变更，已清除本地回答')
  }
  client.removeQueries({
    predicate: (query) => {
      const [kind, owner, id] = query.queryKey
      return (
        ['wiki', 'vector', 'copies'].includes(String(kind))
        || (kind === 'documents' && !query.isActive())
        || (['document', 'chunks'].includes(String(kind)) && (!documentId || owner === documentId))
        || (['revisions', 'revisionPending'].includes(String(kind)) && (!documentId || id === documentId))
      )
    },
  })
}

import { describe, expect, it, vi } from 'vitest'
import { act, renderHook } from '@testing-library/react'
import { hasActiveDocuments, usePollingTimeout } from './hooks'
import type { DocumentItem } from './schemas'

const baseDoc = {
  id: 'a1b2c3d4-0000-4000-8000-000000000001',
  categoryId: '6c1f0d9a-2b3e-4c1a-9d7e-0a1b2c3d4e5f',
  categoryName: '知识库',
  sourceType: 'UPLOAD',
  title: '文档',
  errorCode: null,
  errorMessage: null,
  fileName: 'a.txt',
  fileExtension: 'txt',
  mimeType: 'text/plain',
  fileSize: 60,
  charCount: 60,
  chunkCount: 1,
  embeddingModel: 'embedding-3',
  embeddingDimensions: 1024,
  processingAttempts: 1,
  createdAt: '2026-12-05T02:00:00Z',
  updatedAt: '2026-12-05T02:00:42Z',
  processedAt: null,
}

function doc(status: string): DocumentItem {
  return { ...baseDoc, status } as unknown as DocumentItem
}

describe('document hooks', () => {
  it('hasActiveDocuments_trueOnlyForPendingOrProcessing', () => {
    expect(hasActiveDocuments([doc('PENDING'), doc('READY')])).toBe(true)
    expect(hasActiveDocuments([doc('PROCESSING')])).toBe(true)
    expect(hasActiveDocuments([doc('READY'), doc('FAILED')])).toBe(false)
    expect(hasActiveDocuments([])).toBe(false)
  })

  it('usePollingTimeout_resetsAndFiresAfterMaxDuration', () => {
    vi.useFakeTimers()
    try {
      const { result, rerender } = renderHook(({ polling }) => usePollingTimeout(polling), {
        initialProps: { polling: false },
      })
      expect(result.current).toBe(false)
      rerender({ polling: true })
      act(() => { vi.advanceTimersByTime(1000 * 60 * 9) })
      expect(result.current).toBe(false)
      act(() => { vi.advanceTimersByTime(1000 * 60 * 2) })
      expect(result.current).toBe(true)
      rerender({ polling: false })
      rerender({ polling: true })
      act(() => { vi.advanceTimersByTime(1000 * 60 * 2) })
      expect(result.current).toBe(false)
    } finally {
      vi.useRealTimers()
    }
  })
})

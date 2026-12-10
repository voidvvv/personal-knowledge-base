import { afterEach, describe, expect, it, vi } from 'vitest'
import { copyText } from './copyText'

/** F1 修复的自测：有 clipboard 用 clipboard；没有时降级 legacy 路径；全不可用返回 false 不抛错。 */
describe('copyText', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('asyncClipboardAvailable_usesWriteText', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    vi.stubGlobal('navigator', { clipboard: { writeText } })
    expect(await copyText('hello')).toBe(true)
    expect(writeText).toHaveBeenCalledWith('hello')
  })

  it('noClipboard_usesLegacyExecCommand', async () => {
    vi.stubGlobal('navigator', {})
    const execCommand = vi.fn(() => true)
    vi.stubGlobal('document', {
      createElement: vi.fn(() => ({
        value: '',
        setAttribute: vi.fn(),
        style: {},
        remove: vi.fn(),
      })),
      body: { appendChild: vi.fn() },
      execCommand,
    })
    expect(await copyText('hello')).toBe(true)
    expect(execCommand).toHaveBeenCalledWith('copy')
  })

  it('noClipboard_execCommandFails_returnsFalse', async () => {
    vi.stubGlobal('navigator', {})
    vi.stubGlobal('document', {
      createElement: vi.fn(() => ({
        value: '',
        setAttribute: vi.fn(),
        style: {},
        remove: vi.fn(),
      })),
      body: { appendChild: vi.fn() },
      execCommand: vi.fn(() => false),
    })
    expect(await copyText('hello')).toBe(false)
  })
})

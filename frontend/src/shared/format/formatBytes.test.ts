import { describe, expect, it } from 'vitest'
import { formatBytes } from './formatBytes'

/** 评审 S6：大小列照效果图格式化（2.4 MB / 28 KB），不再显示原始字节数。 */
describe('formatBytes', () => {
  it('bytes_below1KB_stayAsB', () => {
    expect(formatBytes(0)).toBe('0 B')
    expect(formatBytes(512)).toBe('512 B')
    expect(formatBytes(1023)).toBe('1023 B')
  })

  it('kiloBytes_roundToIntegers', () => {
    expect(formatBytes(1024)).toBe('1 KB')
    expect(formatBytes(28 * 1024)).toBe('28 KB')
    expect(formatBytes(28672 + 500)).toBe('28 KB')
  })

  it('megaBytes_oneDecimal', () => {
    expect(formatBytes(1024 * 1024)).toBe('1.0 MB')
    expect(formatBytes(2457694)).toBe('2.3 MB')
    expect(formatBytes(3 * 1024 * 1024 + 500 * 1024)).toBe('3.5 MB')
  })

  it('gigaBytes_oneDecimal', () => {
    expect(formatBytes(1024 * 1024 * 1024)).toBe('1.0 GB')
  })
})

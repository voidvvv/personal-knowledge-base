/**
 * 评审 S6：文件大小格式化，照效果图（2.4 MB / 28 KB），不再显示原始字节数。
 * B 整数；KB 取整；MB/GB 一位小数（单文件上限 20MB，GB 仅防御性兜底）。
 */
const KB = 1024
const MB = 1024 * 1024
const GB = 1024 * 1024 * 1024

export function formatBytes(bytes: number): string {
  if (bytes < KB) {
    return `${bytes} B`
  }
  if (bytes < MB) {
    return `${Math.round(bytes / KB)} KB`
  }
  if (bytes < GB) {
    return `${(bytes / MB).toFixed(1)} MB`
  }
  return `${(bytes / GB).toFixed(1)} GB`
}

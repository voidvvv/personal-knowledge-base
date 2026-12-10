// 里程碑一评审 F1（2026-12-10）：navigator.clipboard 只在安全上下文存在，
// 局域网 http 地址下 navigator.clipboard 是 undefined，直接调 writeText 抛 TypeError。
// 降级路径：临时 textarea + document.execCommand('copy')，也不可用时返回 false，不抛错。

function hasAsyncClipboard(): boolean {
  const clip = navigator.clipboard
  return typeof clip?.writeText === 'function'
}

function legacyCopy(text: string): boolean {
  const area = document.createElement('textarea')
  area.value = text
  area.setAttribute('readonly', '')
  area.style.position = 'fixed'
  area.style.left = '-9999px'
  document.body.appendChild(area)
  const ok = document.execCommand('copy')
  area.remove()
  return ok
}

export async function copyText(text: string): Promise<boolean> {
  if (hasAsyncClipboard()) {
    try {
      await navigator.clipboard.writeText(text)
      return true
    } catch {
      // 拒绝时降级到 legacy 路径
    }
  }
  if (typeof document?.execCommand !== 'function') {
    return false
  }
  try {
    return legacyCopy(text)
  } catch {
    return false
  }
}

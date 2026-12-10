// 里程碑一评审 F1（2026-12-10）：crypto.randomUUID 只在安全上下文（HTTPS 或 localhost）存在；
// 手机经局域网 http 地址打开主应用时它是 undefined，每个接口请求在发出前就抛错。
// 标识符统一从这里生成：
// 1) 有 crypto.randomUUID → 直接用；
// 2) 没有 → crypto.getRandomValues 兜底拼十六进制串；
// 3) 也不可用 → 时间戳 + 随机数 + 计数器兜底。

function randomHexOf(len: number): string | null {
  const c = globalThis.crypto
  if (!c || typeof c.getRandomValues !== 'function') {
    return null
  }
  const bytes = new Uint8Array(len)
  c.getRandomValues(bytes)
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('')
}

function uuidShape(hex: string): string {
  return [
    hex.slice(0, 8),
    hex.slice(8, 12),
    hex.slice(12, 16),
    hex.slice(16, 20),
    hex.slice(20, 32),
  ].join('-')
}

let fallbackCounter = 0

export function generateId(): string {
  const c = globalThis.crypto
  if (c && typeof c.randomUUID === 'function') {
    return c.randomUUID()
  }
  const hex = randomHexOf(16)
  if (hex === null) {
    fallbackCounter += 1
    const ts = Date.now().toString(36)
    const rnd = Math.random().toString(36).slice(2, 10)
    return `id-${ts}-${rnd}-${fallbackCounter}`
  }
  return uuidShape(hex)
}

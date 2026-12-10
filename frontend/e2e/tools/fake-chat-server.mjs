/**
 * e2e 用的本地假对话模型（DeepSeek /chat/completions 协议，流式 SSE）。
 *
 * 用途：17.12.2 #14/#15（网页对话按时间查）需要时间解析那一步的模型输出可复现——
 * 真实模型对「上个月的时候」可能解析成时间点也可能解析成时间范围，e2e 断言不了。
 * 照 12.5.4「后端用 mock profile 或本地假服务」的现有做法：后端进程把 DEEPSEEK_BASE_URL
 * 指到本服务，向量化仍用真实智谱 embedding（ZAI_API_KEY），检索行为不掺假。
 *
 * 三类请求的应答规则（按 system 提示词里的标记区分，17.7/17.6.6 的原文）：
 * - 时间解析助手：从 <current_time>（北京时间，yyyy-MM-dd HH:mm 星期X）取当前时间，
 *   「上个月」→ 时间点=上个月 15 号（只给日期）；「上周」→ 范围=上个周一 00:00 起到本周一 00:00
 *   （北京时间，含头不含尾）；其余问题按没有时间意图回答。
 * - 检索查询改写助手：原样返回最后一条 user 消息（改写=不改写）。
 * - 问答助手：固定回答文本（#14/#15 只断言引用面板，不断言回答内容）。
 *
 * 本地运行：node frontend/e2e/tools/fake-chat-server.mjs [端口]（默认 18099）。
 */
import http from 'node:http'

const port = Number(process.argv[2] ?? 18099)
const BEIJING_OFFSET_MS = 8 * 3600 * 1000

/** 北京时间的 yyyy-MM-dd 拆成 {y,m,d}（m 从 1 起）。 */
function beijingDateParts(millis) {
  const shifted = new Date(millis + BEIJING_OFFSET_MS)
  return {
    y: shifted.getUTCFullYear(),
    m: shifted.getUTCMonth() + 1,
    d: shifted.getUTCDate(),
  }
}

function pad2(n) {
  return String(n).padStart(2, '0')
}

/** 北京时间当天 00:00 对应的世界时毫秒数。 */
function beijingMidnightUtcMillis(y, m, d) {
  return Date.UTC(y, m - 1, d) - BEIJING_OFFSET_MS
}

/** 「上周」范围：上个周一 00:00（含）到本周一 00:00（不含），北京时间口径。 */
function lastWeekRange(millis) {
  const { y, m, d } = beijingDateParts(millis)
  const todayBeijingMidnight = beijingMidnightUtcMillis(y, m, d)
  const dayOfWeekBeijing = new Date(todayBeijingMidnight + BEIJING_OFFSET_MS).getUTCDay()
  const daysSinceMonday = (dayOfWeekBeijing + 6) % 7
  const thisMonday = todayBeijingMidnight - daysSinceMonday * 86400_000
  return { from: thisMonday - 7 * 86400_000, to: thisMonday }
}

/** 「上个月」时间点：上个月 15 号（只给日期，当天全天有效）。 */
function lastMonthPoint(millis) {
  const { y, m } = beijingDateParts(millis)
  const lastMonth = m === 1 ? { y: y - 1, m: 12 } : { y, m: m - 1 }
  return { at: beijingMidnightUtcMillis(lastMonth.y, lastMonth.m, 15) }
}

/** 从最后一条 user 消息里取 <current_time> 的正文。 */
function extractCurrentTime(text) {
  const match = /<current_time>([\s\S]*?)<\/current_time>/.exec(text)
  return match === null ? null : match[1]
}

/** 解析 "yyyy-MM-dd HH:mm 星期X" 为世界时毫秒；失败返回 null。 */
function parseBeijingCurrentTime(text) {
  const match = /(\d{4})-(\d{2})-(\d{2}) (\d{2}):(\d{2})/.exec(text ?? '')
  if (match === null) {
    return null
  }
  return Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3]), Number(match[4]), Number(match[5])) - BEIJING_OFFSET_MS
}

/** 时间解析的 JSON 应答（17.6.6 的三种输出之一）。 */
function timeParseAnswer(question, millis) {
  if (question.includes('上个月')) {
    const { at } = lastMonthPoint(millis)
    const { y, m, d } = beijingDateParts(at)
    return JSON.stringify({ type: 'point', at: `${y}-${pad2(m)}-${pad2(d)}` })
  }
  if (question.includes('上周')) {
    const { from, to } = lastWeekRange(millis)
    const fmt = (t) => {
      const p = beijingDateParts(t)
      return `${p.y}-${pad2(p.m)}-${pad2(p.d)}`
    }
    return JSON.stringify({ type: 'range', from: fmt(from), to: fmt(to) })
  }
  return JSON.stringify({ type: 'none' })
}

function extractTagged(text, tag) {
  const match = new RegExp(`<${tag}>([\\s\\S]*?)</${tag}>`).exec(text)
  return match === null ? '' : match[1]
}

/** SSE 流式应答：正文分块发 delta，末尾带 usage 与 finish_reason，再发 [DONE]。 */
function writeStream(res, answerText) {
  res.writeHead(200, {
    'Content-Type': 'text/event-stream',
    'Cache-Control': 'no-cache',
    Connection: 'keep-alive',
  })
  const chunks = answerText.match(/[\s\S]{1,16}/g) ?? ['']
  for (const chunk of chunks) {
    res.write(`data: ${JSON.stringify({ choices: [{ delta: { content: chunk } }] })}\n\n`)
  }
  res.write(`data: ${JSON.stringify({
    choices: [{ delta: {}, finish_reason: 'stop' }],
    usage: { prompt_tokens: 10, completion_tokens: 10 },
  })}\n\n`)
  res.write('data: [DONE]\n\n')
  res.end()
}

const server = http.createServer((req, res) => {
  let body = ''
  req.on('data', (chunk) => {
    body += chunk
  })
  req.on('end', () => {
    let messages = []
    try {
      messages = JSON.parse(body).messages ?? []
    } catch {
      messages = []
    }
    const system = messages.find((m) => m.role === 'system')?.content ?? ''
    const lastUser = [...messages].reverse().find((m) => m.role === 'user')?.content ?? ''
    if (system.includes('时间解析助手')) {
      const question = extractTagged(lastUser, 'current_question')
      const now = parseBeijingCurrentTime(extractCurrentTime(lastUser))
      const answer = now === null ? JSON.stringify({ type: 'none' }) : timeParseAnswer(question, now)
      writeStream(res, answer)
      return
    }
    if (system.includes('检索查询改写助手')) {
      writeStream(res, lastUser)
      return
    }
    writeStream(res, '（假模型）已根据引用的资料生成回答 [1]。')
  })
})

server.listen(port, '127.0.0.1', () => {
  console.log(`fake-chat-server listening on http://127.0.0.1:${port}`)
})

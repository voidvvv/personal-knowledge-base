// 本地端到端协议级检查（02·16.18；任务项 13）。在本地开发服务（wrangler dev, 8788）上跑。
// 用法：node scripts/local-e2e.mjs --token <本地令牌> [--base http://localhost:8788] [--phase full|rate-limit]
//       [--no-match-question <问题>]
// 每项打印原始输出（状态码 + 响应体），供汇报引用。
// 「未匹配」用例依赖数据环境：默认问题与库内容语义远距才必然未匹配（相似度阈值 16.4）。
// 换了数据环境就用 --no-match-question 换问题；断言失败时脚本会打印实际匹配到的库与相似度供核对（F6）。
const rawArgs = process.argv.slice(2);
function argOf(name, fallback) {
  const index = rawArgs.indexOf(name);
  return index >= 0 ? rawArgs[index + 1] : fallback;
}
const base = argOf('--base', 'http://localhost:8788');
const token = argOf('--token');
const phase = argOf('--phase', 'full');
const noMatchQuestion = argOf('--no-match-question', '家常红烧肉的炖煮火候与糖色炒制步骤');
if (!token) {
  console.error('用法：node scripts/local-e2e.mjs --token <本地令牌> [--phase full|rate-limit]');
  process.exit(2);
}
let passed = 0;
let failed = 0;

function step(name) {
  console.log('\n=== ' + name + ' ===');
}

function report(name, condition, detail) {
  if (condition) {
    passed += 1;
    console.log('[PASS] ' + name);
  } else {
    failed += 1;
    console.log('[FAIL] ' + name);
  }
  if (detail !== undefined) {
    console.log(detail);
  }
}

const JSON_HEADERS = { 'Content-Type': 'application/json', Accept: 'application/json, text/event-stream' };

function jsonRpcRequest(id, method, params) {
  return { jsonrpc: '2.0', id, method, params: params ?? {} };
}

async function postMcp(body, headers) {
  return fetch(base + '/mcp', {
    method: 'POST',
    headers: { ...JSON_HEADERS, ...headers },
    body: JSON.stringify(body),
  });
}

function bearer(tokenValue) {
  return { Authorization: 'Bearer ' + tokenValue };
}

async function getAdminLogs(limit) {
  return fetch(base + '/admin/logs?limit=' + (limit ?? 20), {
    headers: { ...bearer(token), Origin: 'http://localhost:5173' },
  });
}


/** MCP 规范允许 JSON 或 SSE 两种响应；SSE 分支取 data 行的 JSON-RPC 响应（16.12 同款解析）。 */
async function parseBody(response) {
  const text = await response.text();
  if (text.startsWith('event:') || text.includes('data:')) {
    for (const line of text.split(/\r?\n/)) {
      if (line.startsWith('data:')) {
        const payload = line.slice(5).trim();
        if (payload) {
          try {
            return JSON.parse(payload);
          } catch {
            // 多行 data 或 ping 注释，继续找
          }
        }
      }
    }
    return { sseUnparsed: text.slice(0, 200) };
  }
  try {
    return JSON.parse(text);
  } catch {
    return { unparsed: text.slice(0, 200) };
  }
}

function firstText(result) {
  const payload = typeof result.content[0].text === 'string' ? result.content[0].text : '';
  try {
    return JSON.parse(payload);
  } catch {
    return payload;
  }
}

async function main() {
  if (phase === 'rate-limit') {
    await rateLimitPhase();
    return;
  }
  step('1 不带令牌 → 401');
  const noToken = await postMcp(jsonRpcRequest(1, 'tools/list'), {});
  report('不带令牌 401', noToken.status === 401, 'HTTP ' + noToken.status + ' ' + (await noToken.text()));

  step('2 带错令牌 → 401');
  const wrongToken = await postMcp(jsonRpcRequest(2, 'tools/list'), bearer('kbmcp_wrong_token_value'));
  report('带错令牌 401', wrongToken.status === 401, 'HTTP ' + wrongToken.status + ' ' + (await wrongToken.text()));

  step('3 GET /mcp → 405');
  const getMcp = await fetch(base + '/mcp', { headers: bearer(token) });
  report('GET /mcp 405', getMcp.status === 405, 'HTTP ' + getMcp.status + ' ' + (await getMcp.text()));
  const getNoToken = await fetch(base + '/mcp');
  report('GET /mcp 无令牌 401（令牌校验先于协议处理）', getNoToken.status === 401, 'HTTP ' + getNoToken.status + ' ' + (await getNoToken.text()));

  step('4 不在允许列表的来源 → 403');
  const badOrigin = await fetch(base + '/mcp', {
    method: 'POST',
    headers: { ...JSON_HEADERS, ...bearer(token), Origin: 'http://evil.example' },
    body: JSON.stringify(jsonRpcRequest(3, 'tools/list')),
  });
  report('恶意 Origin 403', badOrigin.status === 403, 'HTTP ' + badOrigin.status + ' ' + (await badOrigin.text()));

  step('5 允许来源的 OPTIONS 预检 → 204 + CORS 头');
  const preflight = await fetch(base + '/mcp', { method: 'OPTIONS', headers: { Origin: 'http://localhost:5173', 'Access-Control-Request-Method': 'POST', 'Access-Control-Request-Headers': 'authorization,content-type' } });
  const preflightHeaders = Object.fromEntries(preflight.headers);
  report('OPTIONS 204', preflight.status === 204, 'HTTP ' + preflight.status);
  report('Access-Control-Allow-Origin 正确', preflightHeaders['access-control-allow-origin'] === 'http://localhost:5173',
    'Access-Control-Allow-Origin: ' + String(preflightHeaders['access-control-allow-origin']));
  report('Access-Control-Allow-Headers 含 Authorization', String(preflightHeaders['access-control-allow-headers']).includes('Authorization'),
    'Access-Control-Allow-Headers: ' + String(preflightHeaders['access-control-allow-headers']));
  const preflightLogs = await fetch(base + '/admin/logs', { method: 'OPTIONS', headers: { Origin: 'http://localhost:5173', 'Access-Control-Request-Method': 'GET' } });
  report('/admin/logs 预检 204', preflightLogs.status === 204, 'HTTP ' + preflightLogs.status);

  step('6 tools/list 列出三个工具');
  const toolsList = await postMcp(jsonRpcRequest(4, 'tools/list'), bearer(token));
  const toolsListBody = await parseBody(toolsList);
  const toolNames = (toolsListBody.result?.tools ?? []).map((tool) => tool.name).sort();
  report('tools/list 返回三工具', toolsList.status === 200
    && JSON.stringify(toolNames) === JSON.stringify(['list_knowledge_bases', 'search_knowledge_base', 'search_knowledge_base_in']),
  'HTTP ' + toolsList.status + ' tools=' + JSON.stringify(toolNames));

  step('7 三个工具各调用一次成功');
  const listCall = await postMcp(jsonRpcRequest(5, 'tools/call', { name: 'list_knowledge_bases', arguments: {} }), bearer(token));
  const listBody = await parseBody(listCall);
  const listPayload = listBody.result && !listBody.result.isError ? firstText(listBody.result) : null;
  report('list_knowledge_bases 成功', listCall.status === 200 && !listBody.result?.isError && Array.isArray(listPayload?.knowledgeBases),
    'HTTP ' + listCall.status + ' isError=' + String(listBody.result?.isError) + ' count=' + String(listPayload?.count) + '\n' + JSON.stringify(listPayload).slice(0, 400));

  const searchCall = await postMcp(jsonRpcRequest(6, 'tools/call', { name: 'search_knowledge_base', arguments: { question: '契约测试：Java 并发线程池的问题' } }), bearer(token));
  const searchBody = await parseBody(searchCall);
  const searchPayload = searchBody.result && !searchBody.result.isError ? firstText(searchBody.result) : null;
  report('search_knowledge_base 成功', searchCall.status === 200 && !searchBody.result?.isError,
    'HTTP ' + searchCall.status + ' isError=' + String(searchBody.result?.isError) + '\n' + JSON.stringify(searchPayload).slice(0, 500));

  const firstKbId = listPayload?.knowledgeBases?.[0]?.id ?? '';
  const searchInCall = await postMcp(jsonRpcRequest(7, 'tools/call', { name: 'search_knowledge_base_in', arguments: { question: '契约测试：Java 并发线程池的问题', knowledgeBaseIds: firstKbId === '' ? ['11111111-1111-4111-8111-111111111111'] : [firstKbId] } }), bearer(token));
  const searchInBody = await parseBody(searchInCall);
  report('search_knowledge_base_in 成功', searchInCall.status === 200 && !searchInBody.result?.isError,
    'HTTP ' + searchInCall.status + ' isError=' + String(searchInBody.result?.isError) + '\n' + '（id 不存在时 isError=true，见检查 8）');

  step('8 未匹配 / id 不存在 / 参数非法');
  const noMatchCall = await postMcp(jsonRpcRequest(8, 'tools/call', { name: 'search_knowledge_base', arguments: { question: noMatchQuestion } }), bearer(token));
  const noMatchBody = await parseBody(noMatchCall);
  const noMatchPayload = noMatchBody.result && !noMatchBody.result.isError ? firstText(noMatchBody.result) : null;
  const noMatchOk = noMatchCall.status === 200 && !noMatchBody.result?.isError
    && Array.isArray(noMatchPayload?.chunks) && noMatchPayload?.chunks?.length === 0
    && String(noMatchPayload?.message).includes('未匹配到知识库');
  report('未匹配 → 正常结果 + 未匹配文案', noMatchOk,
    'isError=' + String(noMatchBody.result?.isError)
    + ' message=' + String(noMatchPayload?.message).slice(0, 120)
    + (noMatchOk ? '' : '\n（未匹配断言失败——该用例依赖数据环境（见脚本头注释）。实际匹配结果：'
      + JSON.stringify(noMatchPayload?.matchedKnowledgeBases?.map((kb) => ({
        name: kb.name,
        similarity: Number(kb.similarity).toFixed(4),
      })) ?? null)));

  const missingId = 'ffffffff-ffff-4fff-8fff-ffffffffffff';
  const missingCall = await postMcp(jsonRpcRequest(9, 'tools/call', { name: 'search_knowledge_base_in', arguments: { question: '任意问题', knowledgeBaseIds: [missingId] } }), bearer(token));
  const missingBody = await parseBody(missingCall);
  const missingText = missingBody.result?.content?.[0]?.text ?? '';
  report('id 不存在 → isError + 不存在文案', missingCall.status === 200 && missingBody.result?.isError === true
    && missingText.includes('知识库不存在'),
  'isError=' + String(missingBody.result?.isError) + ' text=' + missingText.slice(0, 160));

  const invalidCall = await postMcp(jsonRpcRequest(10, 'tools/call', { name: 'search_knowledge_base', arguments: { question: '' } }), bearer(token));
  const invalidBody = await parseBody(invalidCall);
  const invalidText = invalidBody.result?.content?.[0]?.text ?? '';
  report('参数非法 → isError + 指明参数', invalidCall.status === 200 && invalidBody.result?.isError === true
    && invalidText.includes('question'),
  'isError=' + String(invalidBody.result?.isError) + ' text=' + invalidText.slice(0, 200));

  step('9 /admin/logs 能看到刚才的调用记录');
  const logsResponse = await getAdminLogs(20);
  const logsBody = await logsResponse.json();
  const logTools = (logsBody.logs ?? []).map((row) => row.toolName);
  report('/admin/logs 200', logsResponse.status === 200, 'HTTP ' + logsResponse.status);
  report('日志含本轮 list_knowledge_bases', logTools.includes('list_knowledge_bases'), 'tools=' + JSON.stringify(logTools.slice(0, 8)));
  report('日志含 FAILED 记录（id 不存在）', (logsBody.logs ?? []).some((row) => row.status === 'FAILED' && row.errorCode === 'KB_NOT_FOUND'),
    'sample=' + JSON.stringify((logsBody.logs ?? []).find((row) => row.status === 'FAILED')));

  step('汇总');
  console.log('PASS=' + passed + ' FAIL=' + failed);
  if (failed > 0) {
    process.exit(1);
  }
}

async function rateLimitPhase() {
  step('10 限流（MCP_RATE_LIMIT_PER_MIN 已调小为 2）→ 超限 429');
  const first = await postMcp(jsonRpcRequest(1, 'tools/list'), bearer(token));
  const second = await postMcp(jsonRpcRequest(2, 'tools/list'), bearer(token));
  const third = await postMcp(jsonRpcRequest(3, 'tools/list'), bearer(token));
  report('第 1、2 个请求放行（200）', first.status === 200 && second.status === 200, 'HTTP ' + first.status + ', ' + second.status);
  report('第 3 个请求超限 429', third.status === 429, 'HTTP ' + third.status + ' ' + (await third.text()));
  console.log('PASS=' + passed + ' FAIL=' + failed);
  if (failed > 0) {
    process.exit(1);
  }
}

main().catch((error) => {
  console.error('e2e 失败：' + (error instanceof Error ? error.stack : String(error)));
  process.exit(1);
});

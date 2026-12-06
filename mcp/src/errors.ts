// 工具层错误（02·16.4 错误表）：文案照表；error_code 供运行日志用（02·16.8）。
export class ToolError extends Error {
  readonly errorCode: string;

  constructor(errorCode: string, message: string) {
    super(message);
    this.name = 'ToolError';
    this.errorCode = errorCode;
  }
}

export const ZHIPU_AUTH_MESSAGE = '向量化服务鉴权失败，请检查 MCP 服务的智谱密钥配置';
export const ZHIPU_UNAVAILABLE_MESSAGE = '向量化服务暂时不可用，请稍后重试';
export const SQL_FAILED_MESSAGE = '检索失败，请稍后重试';

export const NO_MATCH_MESSAGE =
  '未匹配到知识库：问题与所有知识库的描述相似度都低于阈值。'
  + '建议先调用 list_knowledge_bases 查看全部知识库，'
  + '再决定用哪个库检索（可用 search_knowledge_base_in 指定 id）。';

export function categoryNotFoundMessage(missingIds: readonly string[]): string {
  return `知识库不存在：${missingIds.join(', ')}。建议先调用 list_knowledge_bases 查询有效的知识库 id。`;
}

package com.zhaokx.personalkb.llm;

import java.util.List;

/**
 * 向量化网关接口（4.3：外部模型可替换）。实现方：llm.zhipu（M2）、llm.mock。
 * 输入文本列表，返回与输入一一对应的向量批次。
 */
public interface EmbeddingGateway {

    /** 批量向量化；输入不可为空列表，返回批次与输入等长。 */
    EmbeddingBatch embed(List<String> inputs);
}

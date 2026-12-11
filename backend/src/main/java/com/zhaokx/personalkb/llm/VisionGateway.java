package com.zhaokx.personalkb.llm;

/**
 * 17.9.4 / D35 视觉模型接口：一张图一次调用，返回「图里有什么 + 图里有哪些文字」
 * 的整段文本。失败抛 {@link LlmException}（带 7.3 的 LLM_* 错误码）；
 * 实现不得记录图片字节、base64 或密钥。
 */
public interface VisionGateway {

    /** 识别一张图片；image 是服务端存储里的原始字节，mimeType 是入库时校验过的白名单值。 */
    String describeImage(byte[] image, String mimeType);
}

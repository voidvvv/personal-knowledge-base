package com.zhaokx.personalkb.document.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 17.5.1 步骤 3 / 20.2：入库管线读备忘正文的 SPI。document 模块不依赖 memo 模块，
 * 实现由 memo 模块桥接（MemoContentReaderBridge），方向与 WebPageContentStore 相同。
 * 按文档编号返回备忘的合成文字（正文加图片识别文字，17.9.2）；图片识别属于后面的
 * 里程碑，这一批合成的文字就是正文本身。
 * empty = 备忘行读不到（17.5.1 步骤 3：按失败处理）；
 * 文字为空白 = 纯图片备忘（识别未完成），入库按 17.5.1 末尾的例外处理。
 */
public interface MemoContentReader {

    Optional<String> contentFor(UUID documentId);

    /**
     * 17.10 第 20 行 / 20.5：强制删除知识库的清理链路收集存储键时，
     * 把这条备忘全部图片的存储键收进来（尽力删除，与原始文件同一口径）。
     */
    List<String> imageStorageKeysFor(UUID documentId);
}

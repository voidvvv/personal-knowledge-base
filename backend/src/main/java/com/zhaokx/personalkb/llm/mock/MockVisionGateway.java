package com.zhaokx.personalkb.llm.mock;

import com.zhaokx.personalkb.llm.VisionGateway;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 假视觉模型（mock profile）：不调用任何外部服务，按图片字节给出确定性的两段文字。
 * 只用于本地联调与测试；输出带「mock」标记，避免被当成真实识别结果。
 */
public final class MockVisionGateway implements VisionGateway {

    @Override
    public String describeImage(byte[] image, String mimeType) {
        return "图里是一张合成测试图片（mock 视觉模型，未调用真实服务）。\n"
                + "文字：样图 " + shortHash(image) + " 600 元";
    }

    private static String shortHash(byte[] image) {
        if (image == null || image.length == 0) {
            return "空";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(image);
            return HexFormat.of().formatHex(digest, 0, 4);
        } catch (NoSuchAlgorithmException ex) {
            return "无摘要";
        }
    }
}

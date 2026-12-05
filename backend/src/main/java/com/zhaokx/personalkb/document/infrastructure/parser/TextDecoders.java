package com.zhaokx.personalkb.document.infrastructure.parser;

import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * 3.4 文本编码解码：有 BOM 按 BOM；否则先按 UTF-8 严格解码，
 * 失败回退 GB18030（兼容 GBK、GB2312，适合中文 Windows 文件）。
 */
public final class TextDecoders {

    private static final Charset GB18030 = Charset.forName("GB18030");

    private TextDecoders() {
    }

    public static String decode(byte[] bytes) {
        Charset bomCharset = charsetByBom(bytes);
        if (bomCharset != null) {
            return new String(bytes, bomCharset);
        }
        String strictUtf8 = decodeStrictUtf8(bytes);
        if (strictUtf8 != null) {
            return strictUtf8;
        }
        return new String(bytes, GB18030);
    }

    private static String decodeStrictUtf8(byte[] bytes) {
        var decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            return decoder.decode(ByteBuffer.wrap(bytes)).toString();
        } catch (Exception ex) {
            return null;
        }
    }

    private static Charset charsetByBom(byte[] bytes) {
        if (hasBom(bytes, 0xEF, 0xBB, 0xBF)) {
            return StandardCharsets.UTF_8;
        }
        if (hasBom(bytes, 0xFF, 0xFE)) {
            return StandardCharsets.UTF_16LE;
        }
        if (hasBom(bytes, 0xFE, 0xFF)) {
            return StandardCharsets.UTF_16BE;
        }
        return null;
    }

    private static boolean hasBom(byte[] bytes, int... signature) {
        if (bytes.length < signature.length) {
            return false;
        }
        for (int i = 0; i < signature.length; i++) {
            if ((bytes[i] & 0xFF) != signature[i]) {
                return false;
            }
        }
        return true;
    }
}

package com.zhaokx.personalkb.document.infrastructure.storage;

import com.zhaokx.personalkb.document.domain.FileStorage.StoredObject;
import com.zhaokx.personalkb.document.domain.StorageException;
import com.zhaokx.personalkb.document.domain.StorageKey;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

/**
 * ListObjectsV2 响应解析（分页的 IsTruncated / NextContinuationToken 与 Contents 列表）。
 * 用禁用 DTD/外部实体的 SAX 解析，避免被桶内对象键构造的 XML 注入。
 */
final class S3ListParser {

    private S3ListParser() {
    }

    record Page(List<StoredObject> objects, boolean truncated, String nextToken) {
    }

    static Page parse(byte[] body, String prefix) {
        Handler handler = new Handler(prefix);
        try {
            SAXParserFactory factory = SAXParserFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setNamespaceAware(false);
            factory.newSAXParser().parse(new InputSource(new ByteArrayInputStream(body)), handler);
            return new Page(List.copyOf(handler.objects), handler.truncated, handler.nextToken);
        } catch (Exception ex) {
            throw new StorageException("S3 列表响应解析失败", ex);
        }
    }

    private static final class Handler extends DefaultHandler {

        private final String prefix;
        private final List<StoredObject> objects = new ArrayList<>();
        private final StringBuilder text = new StringBuilder();
        private boolean inContents;
        private String currentElement;
        private String key;
        private String lastModified;
        private long size;
        private boolean truncated;
        private String nextToken;

        Handler(String prefix) {
            this.prefix = prefix;
        }

        @Override
        public void startElement(String uri, String localName, String qName, Attributes attributes) {
            currentElement = qName;
            text.setLength(0);
            if ("Contents".equals(qName)) {
                inContents = true;
                key = null;
                lastModified = null;
                size = 0L;
            }
        }

        @Override
        public void characters(char[] data, int start, int length) {
            if (currentElement != null) {
                text.append(data, start, length);
            }
        }

        @Override
        public void endElement(String uri, String localName, String qName) {
            String value = text.toString();
            if ("Contents".equals(qName)) {
                finishContent();
            } else if (inContents) {
                readContentField(qName, value);
            } else if ("IsTruncated".equals(qName)) {
                truncated = Boolean.parseBoolean(value.trim());
            } else if ("NextContinuationToken".equals(qName)) {
                nextToken = value.trim();
            }
            currentElement = null;
            text.setLength(0);
        }

        private void readContentField(String qName, String value) {
            switch (qName) {
                case "Key" -> key = value.trim();
                case "LastModified" -> lastModified = value.trim();
                case "Size" -> size = parseSize(value);
                default -> {
                    // 其余字段（ETag/StorageClass 等）忽略
                }
            }
        }

        private void finishContent() {
            if (key != null) {
                try {
                    objects.add(new StoredObject(StorageKey.fromObjectKey(prefix, key),
                            parseInstant(lastModified), size));
                } catch (StorageException ex) {
                    // 不在配置前缀内的对象（理论上列表请求已过滤）直接跳过，不删不改
                }
            }
            inContents = false;
            key = null;
            lastModified = null;
            size = 0L;
        }

        private static Instant parseInstant(String value) {
            if (value == null || value.isBlank()) {
                return null;
            }
            try {
                return Instant.parse(value);
            } catch (RuntimeException ex) {
                return null;
            }
        }

        private static long parseSize(String value) {
            try {
                return Long.parseLong(value.trim());
            } catch (RuntimeException ex) {
                return 0L;
            }
        }
    }
}

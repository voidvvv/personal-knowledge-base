package com.zhaokx.personalkb.webingest.domain;

/**
 * 8.2 单次抓取的结果：状态码、归一化内容类型（小写、去参数）、Location 头、
 * 限长读取的响应体。记录不可变。
 */
public record FetchedPage(
        int statusCode,
        String contentType,
        String location,
        byte[] body) {

    public FetchedPage {
        body = body == null ? new byte[0] : body.clone();
    }

    public boolean isRedirect() {
        return statusCode == 301 || statusCode == 302 || statusCode == 303 || statusCode == 307 || statusCode == 308;
    }

    public boolean isSuccess() {
        return statusCode >= 200 && statusCode < 300;
    }
}

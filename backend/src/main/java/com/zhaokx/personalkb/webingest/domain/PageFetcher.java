package com.zhaokx.personalkb.webingest.domain;

import java.net.URI;

/**
 * 8.2 单次 HTTP GET（自动重定向关闭——重定向由应用服务逐跳处理并重新校验）。
 * 实现方在失败时抛 PageFetchException（已带提交期错误码）。
 */
public interface PageFetcher {

    FetchedPage fetch(URI uri);
}

package com.zhaokx.personalkb.webingest.domain;

import java.net.URI;
import java.time.Duration;

/**
 * 8.2 单次 HTTP GET（自动重定向关闭——重定向由应用服务逐跳处理并重新校验）。
 * 实现方在失败时抛 PageFetchException（已带提交期错误码）。
 */
public interface PageFetcher {

    FetchedPage fetch(URI uri);

    /**
     * 8.2 总时长上限（慢速滴流防护，M6 批次）：remainingBudget 是本次提交剩余的
     * 抓取总预算，实现方应把它当作本次调用的硬上限，超时抛
     * PageFetchException(WEB_FETCH_TIMEOUT)。默认忽略预算退回单次抓取，
     * 既有桩实现不受影响。
     */
    default FetchedPage fetch(URI uri, Duration remainingBudget) {
        return fetch(uri);
    }
}

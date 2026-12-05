package com.zhaokx.personalkb.common.api;

import java.util.List;

/**
 * 7.2 分页数据的 data 形状：items/total/page/limit。
 * page 从 1 开始；limit 取值 1-100，默认 20。
 */
public record PageResponse<T>(List<T> items, long total, int page, int limit) {
    public PageResponse {
        items = List.copyOf(items);
    }
}

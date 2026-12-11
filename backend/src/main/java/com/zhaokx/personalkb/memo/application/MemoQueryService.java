package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.PageResponse;
import com.zhaokx.personalkb.memo.domain.MemoQuery;
import com.zhaokx.personalkb.memo.domain.MemoRepository;
import com.zhaokx.personalkb.memo.domain.MemoSort;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 17.4.1 列表与详情（17.10 第 5 行：列表不带有效性条件，四种状态都列出来）。
 * “一次请求里的现在”只取一次：validity 筛选和响应里的状态用同一个 asOf。
 */
@Service
public class MemoQueryService {

    private final MemoRepository memoRepository;

    public MemoQueryService(MemoRepository memoRepository) {
        this.memoRepository = memoRepository;
    }

    /** 17.4.1 列表：默认按记录时间倒序，并列时按编号倒序，翻页不重不漏。 */
    @Transactional(readOnly = true)
    public PageResponse<MemoView> list(MemoQuery query, MemoSort sort, int page, int limit) {
        Instant asOf = Instant.now();
        var items = memoRepository.findByFilters(query, asOf, sort, (page - 1) * limit, limit);
        long total = memoRepository.countByFilters(query, asOf);
        return new PageResponse<>(items, total, page, limit);
    }

    /** 17.4.1 详情：编号不存在或不是备忘时 404。 */
    @Transactional(readOnly = true)
    public MemoView detail(UUID id) {
        return memoRepository.findViewByDocumentId(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "备忘不存在"));
    }
}

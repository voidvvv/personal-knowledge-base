package com.zhaokx.personalkb.document.api;

import com.zhaokx.personalkb.document.application.DocumentUploadService.UploadOutcome;
import com.zhaokx.personalkb.document.application.DocumentUploadService.Match;
import java.util.List;
import java.util.UUID;

/**
 * 7.5 上传接口的响应 data：逐个文件给出结果，某个文件被拒不影响其他文件。
 */
public record UploadResultsResponse(List<Item> results) {

    public static UploadResultsResponse from(List<UploadOutcome> outcomes) {
        List<Item> items = outcomes.stream()
                .map(outcome -> new Item(
                        outcome.fileName(),
                        outcome.accepted(),
                        outcome.documentId(),
                        outcome.accepted() ? null : outcome.code().name(),
                        outcome.message(), outcome.unchanged(), outcome.copyBaseline(), outcome.matches()))
                .toList();
        return new UploadResultsResponse(List.copyOf(items));
    }

    /** 单个文件的受理结果。 */
    public record Item(String fileName, boolean accepted, UUID documentId, String code, String message,
            boolean unchanged, String copyBaseline, List<Match> matches) {
    }
}

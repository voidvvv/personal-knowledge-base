package com.zhaokx.personalkb.webingest.api;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.FieldError;
import com.zhaokx.personalkb.common.web.RequestIdFilter;
import com.zhaokx.personalkb.webingest.application.WebPageIngestService;
import com.zhaokx.personalkb.webingest.application.WebPageIngestService.WebPageIngestResult;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 7.6 网页采集端点。控制器只做三件事：校验参数、调应用服务、转换响应（12.1）。
 */
@RestController
@RequestMapping("/api/v1/web-pages")
public class WebPageController {

    private static final String VALIDATION_MESSAGE = "请求参数不合法";

    private final WebPageIngestService ingestService;

    public WebPageController(WebPageIngestService ingestService) {
        this.ingestService = ingestService;
    }

    /** 提交 URL：受理 202；同 URL 内容未变 200 changed=false（7.6）。 */
    @PostMapping
    public ResponseEntity<ApiResponse<WebPageIngestResponse>> submit(
            @RequestBody WebPageIngestRequest request, HttpServletRequest httpRequest) {
        List<FieldError> problems = validate(request);
        if (!problems.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, VALIDATION_MESSAGE, problems);
        }
        WebPageIngestResult result = ingestService.submit(request.url(), request.categoryId());
        HttpStatus status = result.changed() ? HttpStatus.ACCEPTED : HttpStatus.OK;
        WebPageIngestResponse data = new WebPageIngestResponse(String.valueOf(result.documentId()),
                result.status(), result.errorCode(), result.errorMessage(), result.title(), result.changed());
        return ResponseEntity.status(status).body(ApiResponse.ok(data, requestId(httpRequest)));
    }

    /** 7.6：url 必填；categoryId 必填（知识库存在性由应用服务查库校验，404）。 */
    private static List<FieldError> validate(WebPageIngestRequest request) {
        List<FieldError> problems = new ArrayList<>();
        if (request.url() == null || request.url().isBlank()) {
            problems.add(new FieldError("url", "url 必填"));
        }
        if (request.categoryId() == null) {
            problems.add(new FieldError("categoryId", "categoryId 必填"));
        }
        return problems;
    }

    private static String requestId(HttpServletRequest request) {
        return String.valueOf(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE));
    }
}

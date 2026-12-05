package com.zhaokx.personalkb.system.api;

import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.web.RequestIdFilter;
import com.zhaokx.personalkb.system.application.SystemStatusService;
import com.zhaokx.personalkb.system.application.SystemStatusResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 7.8 系统状态端点。
 */
@RestController
@RequestMapping("/api/v1/system")
public class SystemStatusController {

    private final SystemStatusService statusService;

    public SystemStatusController(SystemStatusService statusService) {
        this.statusService = statusService;
    }

    /** 统一响应体包装的状态数据。 */
    @GetMapping("/status")
    public ApiResponse<SystemStatusResponse> status(HttpServletRequest request) {
        String requestId = String.valueOf(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE));
        return ApiResponse.ok(statusService.getStatus(), requestId);
    }
}

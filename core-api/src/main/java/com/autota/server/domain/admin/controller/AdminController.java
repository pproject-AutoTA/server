package com.autota.server.domain.admin.controller;

import com.autota.server.domain.admin.dto.JudgeFailuresResponse;
import com.autota.server.domain.admin.dto.StatusResponse;
import com.autota.server.domain.admin.service.AdminService;
import com.autota.server.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "관리자")
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin")
public class AdminController {
    private final AdminService adminService;

    /** 채점 실패 이력. 3회 재시도 후에도 채점하지 못한 제출이 최신순으로 나온다. 판정 RE는 포함하지 않는다. */
    @GetMapping("/judge-failures")
    public ApiResponse<JudgeFailuresResponse> getJudgeFailures(
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page는 1 이상이어야 합니다") int page,
            @RequestParam(name = "size", defaultValue = "20")
            @Min(value = 1, message = "size는 1 이상이어야 합니다")
            @Max(value = 100, message = "size는 100 이하여야 합니다") int size) {
        return ApiResponse.ok(adminService.getJudgeFailures(page, size));
    }

    /** 시스템 운영 현황. 큐별 대기 수, 워커 수, 오늘 채점 수, 평균 채점 시간이 나온다. */
    @GetMapping("/status")
    public ApiResponse<StatusResponse> getStatus() {
        return ApiResponse.ok(adminService.getStatus());
    }
}

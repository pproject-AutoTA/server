package com.autota.server.domain.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/** 채점 실패 이력 한 페이지. */
public record JudgeFailuresResponse(
        @Schema(description = "최신순")
        List<Item> items,
        @Schema(description = "현재 페이지", example = "1")
        int page,
        @Schema(description = "페이지 크기", example = "20")
        int size,
        @Schema(description = "전체 건수", example = "1")
        long totalCount
) {
    @Schema(name = "JudgeFailure", description = "채점 자체가 실패한 제출")
    public record Item(
            @Schema(example = "339")
            Long submissionId,
            @Schema(example = "12")
            Long problemId,
            @Schema(description = "최종 실패 시각. 한국 시간", example = "2026-11-07T14:50:12")
            LocalDateTime failedAt,
            @Schema(description = "실패 원인. 워커가 남긴 메시지", example = "Job timeout: pod not scheduled within 60s")
            String reason,
            @Schema(description = "재시도 횟수", example = "3")
            int retryCount
    ) {
    }
}

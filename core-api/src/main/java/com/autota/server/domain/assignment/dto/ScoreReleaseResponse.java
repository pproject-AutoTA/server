package com.autota.server.domain.assignment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

public record ScoreReleaseResponse(
        @Schema(example = "1")
        Long assignmentId,
        @Schema(description = "점수 공개 시각. 한국 시간. 이 시각부터 학생에게 점수가 보인다", example = "2026-12-21T09:00:00")
        LocalDateTime scoreReleaseAt
) {
}

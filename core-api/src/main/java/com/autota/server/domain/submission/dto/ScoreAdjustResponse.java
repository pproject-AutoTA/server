package com.autota.server.domain.submission.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

public record ScoreAdjustResponse(
        @Schema(example = "342")
        Long submissionId,
        @Schema(description = "자동 점수. 조정해도 바뀌지 않는다", example = "66.67")
        BigDecimal autoScore,
        @Schema(description = "조정한 점수", example = "80.5")
        BigDecimal finalScore
) {
}

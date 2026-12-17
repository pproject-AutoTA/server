package com.autota.server.domain.problem.dto;

import com.autota.server.domain.problem.entity.JudgeMode;
import io.swagger.v3.oas.annotations.media.Schema;

public record ProblemCreateResponse(
        @Schema(example = "1")
        Long id,
        @Schema(example = "1")
        Long assignmentId,
        @Schema(example = "두 수의 합")
        String title,
        @Schema(description = "채점 방식. STDIO, PYTEST", example = "STDIO")
        JudgeMode judgeMode,
        @Schema(description = "등록된 테스트케이스 수. 공개와 비공개 합계. PYTEST면 테스트 함수 수", example = "5")
        int testcaseCount
) {
}

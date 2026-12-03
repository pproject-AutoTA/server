package com.autota.server.domain.course.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record StudentCourseResponse (
        @Schema(example = "1")
        Long courseId,
        @Schema(example = "파이썬 프로그래밍")
        String name,
        @Schema(example = "2026-2")
        String semester,
        @Schema(example = "박교수")
        String professorName,
        @Schema(description = "참여한 시각", example = "2026-12-03T10:00:00")
        java.time.LocalDateTime joinedAt
) {
}

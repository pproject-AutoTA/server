package com.autota.server.domain.course.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

public record ProfessorCourseResponse (
        @Schema(example = "1")
        Long id,
        @Schema(example = "파이썬 프로그래밍")
        String name,
        @Schema(example = "2026-2")
        String semester,
        @Schema(description = "학생에게 알려 줄 참여 코드", example = "LK-6ZVH-LW")
        String joinCode,
        @Schema(description = "참여 학생 수", example = "0")
        int studentCount,
        @Schema(example = "2026-12-03T10:00:00")
        LocalDateTime createdAt
) {
}

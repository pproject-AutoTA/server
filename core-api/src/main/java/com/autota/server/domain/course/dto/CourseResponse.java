package com.autota.server.domain.course.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record CourseResponse (
        @Schema(example = "1")
        Long id,
        @Schema(example = "파이썬 프로그래밍")
        String name,
        @Schema(example = "2026-2")
        String semester,
        @Schema(example = "박교수")
        String professorName,
        @Schema(description = "참여 코드", example = "LK-6ZVH-LW")
        String joinCode,
        @Schema(description = "참여 학생 수", example = "32")
        int studentCount,
        @Schema(description = "과제 수", example = "3")
        int assignmentCount
) {
}

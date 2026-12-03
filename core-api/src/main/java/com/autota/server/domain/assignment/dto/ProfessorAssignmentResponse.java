package com.autota.server.domain.assignment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

public record ProfessorAssignmentResponse(
    @Schema(example = "1")
    Long id,
    @Schema(example = "1")
    Long courseId,
    @Schema(example = "1주차 과제")
    String title,
    @Schema(example = "2026-12-20T23:59:00")
    LocalDateTime dueAt,
    @Schema(description = "과제에 등록된 문제 수", example = "0")
    int problemCount
) {
}

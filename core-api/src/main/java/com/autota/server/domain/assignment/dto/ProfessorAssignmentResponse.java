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
    @Schema(description = "전체화면 필수", example = "false")
    boolean fullscreenRequired,
    @Schema(description = "붙여넣기 차단", example = "false")
    boolean pasteBlocked,
    @Schema(description = "과정 기록 수집", example = "false")
    boolean activityLogged,
    @Schema(description = "과제에 등록된 문제 수", example = "0")
    int problemCount
) {
}

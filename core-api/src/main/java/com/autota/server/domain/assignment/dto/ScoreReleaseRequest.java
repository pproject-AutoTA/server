package com.autota.server.domain.assignment.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

public record ScoreReleaseRequest(
        // 형식은 과제 생성의 dueAt과 같다(ProfessorAssignmentRequest).
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss", lenient = OptBoolean.FALSE)
        @Schema(description = "공개할 시각. 한국 시간, 마감 뒤. 생략하거나 null이면 바로 공개", example = "2026-12-21T09:00:00")
        LocalDateTime releaseAt
) {
}

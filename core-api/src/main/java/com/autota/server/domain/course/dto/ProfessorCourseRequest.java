package com.autota.server.domain.course.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ProfessorCourseRequest(
        @NotBlank(message = "수업 이름은 필수입니다")
        @Size(max = 50, message = "수업 이름은 50자 이하여야 합니다")
        @Schema(description = "수업 이름. 50자 이하", example = "파이썬 프로그래밍")
        String name,

        @NotBlank(message = "학기는 필수입니다")
        @Pattern(regexp = "^\\d{4}-[12]$", message = "학기는 YYYY-N 형식이어야 합니다(N은 1 또는 2)")
        @Pattern(regexp = "^\\d{4}-\\d$", message = "학기는 YYYY-N 형식이어야 합니다")
        @Schema(description = "학기. YYYY-N 형식", example = "2026-2")
        String semester
) {
}

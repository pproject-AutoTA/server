package com.autota.server.domain.course.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record StudentCourseRequest (
        @NotBlank(message = "참여 코드는 필수입니다")
        @Size(max = 16, message = "참여 코드는 16자 이하여야 합니다")
        String joinCode
) {
}

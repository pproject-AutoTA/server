package com.autota.server.domain.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record LoginRequest(
        @NotBlank(message = "이메일은 필수입니다")
        @Email(regexp = "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", message = "올바른 이메일 형식이 아닙니다.")
        @Schema(description = "이메일", example = "student1@autota.test")
        String email,

        @NotBlank(message = "비밀번호는 필수입니다")
        @Schema(description = "비밀번호", example = "password1234")
        String password
) {
}

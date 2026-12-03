package com.autota.server.domain.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @NotBlank(message = "이메일은 필수입니다")
        @Email(regexp = "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", message = "올바른 이메일 형식이 아닙니다.")
        @Schema(description = "이메일", example = "student1@autota.test")
        String email,

        @NotBlank(message = "비밀번호는 필수입니다")
        @Size(max = 72, message = "비밀번호는 72자 이하여야 합니다") // bcrypt는 72바이트까지만 쓴다
        @Schema(description = "비밀번호", example = "password1234")
        String password
) {
}

package com.autota.server.domain.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import com.autota.server.domain.user.entity.Role;

public record LoginResponse(
        @Schema(description = "JWT. Authorization 헤더에 Bearer로 넣는다")
        String accessToken,
        @Schema(description = "토큰 유효 시간(초)", example = "3600")
        long expiresIn,
        @Schema(description = "로그인한 사용자")
        UserInfo user
) {
    @Schema(name = "LoginUser")
    public record UserInfo(
            @Schema(example = "1")
            Long id,
            @Schema(example = "김학생")
            String name,
            @Schema(example = "student1@autota.test")
            String email,
            @Schema(description = "STUDENT, PROFESSOR, ADMIN")
            Role role,
            @Schema(description = "학번. 학생이 아니면 null", example = "20231234")
            String studentNo // 학생이 아니면 null (필드는 항상 내려간다)
    ) {}
}

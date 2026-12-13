package com.autota.server.domain.submission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record ScoreAdjustRequest(
        @NotNull(message = "점수는 필수입니다")
        @DecimalMin(value = "0", message = "점수는 0 이상이어야 합니다")
        @DecimalMax(value = "100", message = "점수는 100 이하여야 합니다")
        @Digits(integer = 3, fraction = 2, message = "점수는 소수 둘째 자리까지 쓸 수 있습니다")
        @Schema(description = "조정한 점수. 0~100, 소수 둘째 자리까지", example = "80.5")
        BigDecimal score,

        @NotBlank(message = "조정 사유는 필수입니다")
        @Size(max = 500, message = "조정 사유는 500자 이하여야 합니다")
        @Schema(description = "조정 사유. 500자 이하", example = "부분 점수 인정")
        String reason
) {
}

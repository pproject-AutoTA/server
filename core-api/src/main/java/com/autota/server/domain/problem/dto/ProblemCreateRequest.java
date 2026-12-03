package com.autota.server.domain.problem.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 문제 등록 요청. 테스트케이스와 함께 한 번에 등록한다. */
public record ProblemCreateRequest(
        @NotBlank(message = "문제 제목은 필수입니다")
        @Size(max = 100, message = "문제 제목은 100자 이하여야 합니다")
        @Schema(description = "문제 제목. 100자 이하", example = "두 수의 합")
        String title,

        @NotBlank(message = "문제 설명은 필수입니다")
        @Schema(description = "문제 설명", example = "정수 두 개를 입력받아 합을 출력한다.")
        @Size(max = 10000, message = "문제 설명은 10000자 이하여야 합니다")
        String description,

        @NotBlank(message = "입력 형식은 필수입니다")
        @Size(max = 2000, message = "입력 형식은 2000자 이하여야 합니다")
        @Schema(description = "입력 형식", example = "첫 줄에 정수 a, b가 공백으로 구분되어 주어진다.")
        String inputFormat,

        @NotBlank(message = "출력 형식은 필수입니다")
        @Size(max = 2000, message = "출력 형식은 2000자 이하여야 합니다")
        @Schema(description = "출력 형식", example = "a + b를 출력한다.")
        String outputFormat,

        @NotNull(message = "시간 제한은 필수입니다")
        @Min(value = 100, message = "시간 제한은 100ms 이상이어야 합니다")
        @Max(value = 10000, message = "시간 제한은 10000ms 이하여야 합니다")
        @Schema(description = "시간 제한(ms). 100~10000", example = "2000")
        Integer timeLimitMs,

        @NotNull(message = "메모리 제한은 필수입니다")
        @Min(value = 32, message = "메모리 제한은 32MB 이상이어야 합니다")
        @Max(value = 512, message = "메모리 제한은 512MB 이하여야 합니다")
        @Schema(description = "메모리 제한(MB). 32~512", example = "128")
        Integer memoryLimitMb,

        @NotNull(message = "재제출 허용 여부는 필수입니다")
        @Schema(description = "재제출 허용 여부", example = "true")
        Boolean resubmitAllowed,

        @NotEmpty(message = "테스트케이스는 1건 이상이어야 합니다")
        @MaxTestcaseBytes
        @Valid
        @Schema(description = "테스트케이스. 1건 이상")
        List<@NotNull(message = "테스트케이스는 null일 수 없습니다") Testcase> testcases
) {
    @Schema(name = "ProblemCreateTestcase")
    public record Testcase(
            /** 입력이 없는 문제도 있어 빈 문자열은 허용한다. */
            @NotNull(message = "입력은 필수입니다")
            @Schema(description = "입력. 입력이 없는 문제는 빈 문자열", example = "1 2")
            String input,

            @NotNull(message = "기대 출력은 필수입니다")
            @Schema(description = "기대 출력", example = "3")
            String expectedOutput,

            @JsonProperty("isPublic") // 이름을 고정하지 않으면 JSON에서 "public"으로 읽힐 수 있다
            @NotNull(message = "공개 여부는 필수입니다")
            @Schema(description = "학생에게 보이는 케이스인지", example = "true")
            Boolean isPublic
    ) {
    }
}

package com.autota.server.domain.problem.dto;

import com.autota.server.domain.problem.entity.JudgeMode;
import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 문제 등록 요청. 테스트케이스(STDIO)나 테스트 코드(PYTEST)와 함께 한 번에 등록한다. */
// 방식마다 보낼 수 있는 필드가 달라, 필드별 예시를 모두 채우면 400이 난다. 그대로 보낼 수 있는 STDIO 예시를 둔다.
@Schema(example = """
        {"title": "두 수의 합", "description": "정수 두 개를 입력받아 합을 출력한다.",
         "inputFormat": "첫 줄에 정수 a, b가 공백으로 구분되어 주어진다.", "outputFormat": "a + b를 출력한다.",
         "timeLimitMs": 2000, "memoryLimitMb": 128, "resubmitAllowed": true, "judgeMode": "STDIO",
         "testcases": [{"input": "1 2", "expectedOutput": "3", "isPublic": true}]}""")
@ValidJudgeMode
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

        @Schema(description = "채점 방식. 입출력 비교(STDIO)나 pytest(PYTEST). 생략하면 STDIO", example = "STDIO",
                defaultValue = "STDIO")
        JudgeMode judgeMode,

        @Schema(description = "공개 pytest 파일. PYTEST에서 hiddenTestCode와 둘 중 하나는 필수이고 STDIO면 보내지 않는다. "
                + "64KB 이하. 최상위 test_ 함수 하나가 케이스 하나가 된다")
        String publicTestCode,

        @Schema(description = "비공개 pytest 파일. 조건은 publicTestCode와 같다. 학생 API의 응답에 넣지 않는다. "
                + "다만 학생 코드가 채점 중에 읽어 실패 메시지에 실을 수 있고, 그 메시지는 마감 뒤에 보인다")
        String hiddenTestCode,

        @MaxTestcaseBytes
        @Valid
        @Schema(description = "테스트케이스. STDIO면 1건 이상, PYTEST면 보내지 않거나 빈 배열")
        List<@NotNull(message = "테스트케이스는 null일 수 없습니다") Testcase> testcases
) {
    public ProblemCreateRequest {
        judgeMode = judgeMode == null ? JudgeMode.STDIO : judgeMode;
        publicTestCode = blankToNull(publicTestCode);
        hiddenTestCode = blankToNull(hiddenTestCode);
    }

    private static String blankToNull(String code) {
        return code == null || code.isBlank() ? null : code;
    }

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

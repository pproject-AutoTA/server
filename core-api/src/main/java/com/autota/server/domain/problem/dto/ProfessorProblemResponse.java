package com.autota.server.domain.problem.dto;

import com.autota.server.domain.problem.entity.JudgeMode;
import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.LocalDateTime;
import java.util.List;

/** 문제 상세(교수). 비공개 케이스까지 전부 내린다(응답 testcases에 isPublic=false인 케이스도 포함). */
@Schema(description = "문제 상세(교수)")
public record ProfessorProblemResponse(
        @Schema(example = "1")
        Long id,
        @Schema(example = "1")
        Long assignmentId,
        @Schema(example = "1")
        Long courseId,
        @Schema(example = "두 수의 합")
        String title,
        @Schema(example = "정수 두 개를 입력받아 합을 출력한다.")
        String description,
        @Schema(example = "첫 줄에 정수 a, b가 공백으로 구분되어 주어진다.")
        String inputFormat,
        @Schema(example = "a + b를 출력한다.")
        String outputFormat,
        @Schema(description = "채점 방식. STDIO, PYTEST", example = "STDIO")
        JudgeMode judgeMode,
        @Schema(description = "공개 pytest 파일. STDIO이거나 공개 파일이 없으면 null",
                example = "from solution import add\n\n\ndef test_add():\n    assert add(1, 2) == 3\n")
        String publicTestCode,
        @Schema(description = "비공개 pytest 파일. STDIO이거나 비공개 파일이 없으면 null",
                example = "from solution import add\n\n\ndef test_add():\n    assert add(1, 2) == 3\n")
        String hiddenTestCode,
        /** 엔티티의 cpuTimeLimitMs */
        @Schema(description = "시간 제한(ms)", example = "2000")
        int timeLimitMs,
        @Schema(description = "메모리 제한(MB)", example = "128")
        int memoryLimitMb,
        /** 엔티티의 allowResubmit */
        @Schema(description = "재제출 허용 여부", example = "true")
        boolean resubmitAllowed,
        /** 과제 마감. Asia/Seoul 기준 */
        @Schema(description = "과제 마감. 한국 시간", example = "2026-12-20T23:59:00")
        LocalDateTime dueAt,
        @Schema(description = "과제의 전체화면 필수 설정", example = "false")
        boolean fullscreenRequired,
        @Schema(description = "과제의 붙여넣기 차단 설정", example = "false")
        boolean pasteBlocked,
        @Schema(description = "과제의 과정 기록 수집 설정", example = "false")
        boolean activityLogged,
        @Schema(description = "비공개 케이스까지 전부")
        List<Testcase> testcases
) {
    @Schema(name = "ProfessorTestcase")
    public record Testcase(
            /** 엔티티의 orderNo */
            @Schema(description = "케이스 번호", example = "1")
            int no,
            @Schema(description = "테스트 함수 이름. STDIO면 null", example = "test_add")
            String name,
            @Schema(description = "PYTEST면 null", example = "1 2")
            String input,
            @Schema(description = "PYTEST면 null", example = "3")
            String expectedOutput,
            @JsonProperty("isPublic") // 이름을 고정하지 않으면 JSON에서 "public"으로 나갈 수 있다
            @Schema(description = "학생에게 보이는 케이스인지", example = "true")
            boolean isPublic
    ) {
    }
}

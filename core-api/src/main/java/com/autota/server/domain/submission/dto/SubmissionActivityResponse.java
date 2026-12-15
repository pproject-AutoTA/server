package com.autota.server.domain.submission.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/** 제출 과정 지표(교수). 학생에게는 어떤 API로도 내리지 않는다. 화면 이탈 기록은 여기 없다. */
public record SubmissionActivityResponse(
        @Schema(example = "342")
        Long submissionId,
        @Schema(example = "7")
        Long problemId,
        @Schema(example = "10")
        Long studentId,
        @Schema(description = "과제의 과정 기록 수집 설정. false면 activity는 null이고 라벨은 빈 배열이다", example = "true")
        boolean activityLogged,
        @Schema(description = "제출 때 브라우저가 보낸 과정 기록. 보내지 않았거나 읽을 수 없는 값이었으면 null")
        Activity activity,
        @Schema(description = "서버가 붙인 의심 라벨. 붙은 것이 없으면 빈 배열")
        List<SuspicionLabel> suspicionLabels,
        @Schema(description = "테스트 변조 의심. 반드시 실패해야 하는 pytest 테스트까지 통과했으면 true. "
                + "입출력 비교 문제이거나 채점이 끝나지 않았거나 확인하지 못했으면 null", example = "false")
        Boolean tamperSuspected
) {
    @Schema(name = "SubmissionActivity", description = "과정 기록. 학생 브라우저가 보고한 값이다")
    public record Activity(
            @Schema(description = "문제를 연 시각. 학생 기기의 시계 기준. 응답은 한국 시간이다. "
                    + "요청에서는 오프셋이 없으면 한국 시간으로 읽고, Z나 +09:00 같은 오프셋이 붙어 있어도 받는다",
                    example = "2026-12-11T14:00:12")
            LocalDateTime openedAt,
            @Schema(description = "입력이 있었던 시간 합(ms)", example = "600000")
            Long activeMs,
            @Schema(description = "타이핑으로 넣은 글자 수", example = "480")
            Integer insertedChars,
            @Schema(description = "지운 글자 수", example = "80")
            Integer deletedChars,
            @Schema(description = "한 번의 입력으로 들어온 최대 글자 수", example = "12")
            Integer maxInsertChars,
            @Schema(description = "붙여넣기·끌어다 놓기 시도 횟수", example = "0")
            Integer pasteAttempts,
            @Schema(description = "붙여넣기로 실제 들어간 글자 수", example = "0")
            Integer pastedChars,
            @Schema(description = "제출하는 code의 글자 수(브라우저가 센 값)", example = "400")
            Integer finalCodeLength
    ) {
    }
}

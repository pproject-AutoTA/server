package com.autota.server.domain.submission.dto;

import com.autota.server.domain.submission.entity.SubmissionStatus;
import com.autota.server.domain.submission.entity.Verdict;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 제출 검토 목록의 학생 1명. 제출하지 않은 학생도 한 행으로 나온다. */
public record ProfessorSubmissionsResponse(
        @Schema(example = "10")
        Long studentId,
        @Schema(example = "김학생")
        String studentName,
        @Schema(example = "20231234")
        String studentNo,
        @Schema(description = "성적 대상인 마지막 제출. 제출이 없으면 null")
        Latest submission
) {
    @Schema(name = "ProfessorLatestSubmission", description = "학생이 이 문제에 낸 마지막 제출")
    public record Latest(
            @Schema(example = "342")
            Long submissionId,
            @Schema(description = "PENDING, RUNNING, DONE, FAILED", example = "DONE")
            SubmissionStatus status,
            @Schema(description = "판정. 채점 전·FAILED면 null", example = "WA")
            Verdict verdict,
            @Schema(description = "통과한 케이스 수. 채점 전·FAILED면 null", example = "2")
            Integer passedCount,
            @Schema(description = "전체 케이스 수. 공개와 비공개 합계", example = "3")
            int totalCount,
            @Schema(description = "제출 시각. 한국 시간", example = "2026-11-20T15:08:00")
            LocalDateTime submittedAt,
            @Schema(description = "자동 점수(100점 만점). 채점 전·FAILED면 null", example = "66.67")
            BigDecimal autoScore,
            @Schema(description = "교수가 조정한 점수. 조정한 적이 없으면 null이고, 그때 성적은 autoScore다", example = "80.5")
            BigDecimal finalScore,
            @Schema(description = "의심 라벨. 과정 기록 수집을 켠 과제에서만 붙고, 붙은 것이 없으면 빈 배열")
            List<SuspicionLabel> suspicionLabels,
            @Schema(description = "테스트 변조 의심. 반드시 실패해야 하는 pytest 테스트까지 통과했으면 true. "
                    + "입출력 비교 문제이거나 채점이 끝나지 않았거나 확인하지 못했으면 null", example = "false")
            Boolean tamperSuspected
    ) {
    }
}

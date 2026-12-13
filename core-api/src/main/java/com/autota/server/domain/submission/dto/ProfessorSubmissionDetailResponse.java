package com.autota.server.domain.submission.dto;

import com.autota.server.domain.submission.entity.SubmissionStatus;
import com.autota.server.domain.submission.entity.Verdict;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 제출 상세(교수). 값이 없는 필드도 빼지 않고 null로 내린다. */
public record ProfessorSubmissionDetailResponse(
        @Schema(example = "342")
        Long id,
        @Schema(example = "7")
        Long problemId,
        @Schema(example = "10")
        Long studentId,
        @Schema(example = "김학생")
        String studentName,
        @Schema(example = "20231234")
        String studentNo,
        @Schema(description = "PENDING, RUNNING, DONE, FAILED", example = "DONE")
        SubmissionStatus status,
        @Schema(description = "판정. DONE이 아니면 null", example = "WA")
        Verdict verdict,
        @Schema(description = "학생이 낸 코드")
        String code,
        @Schema(description = "제출 시각. 한국 시간", example = "2026-11-20T15:08:00")
        LocalDateTime submittedAt,
        @Schema(description = "채점 완료 시각. 채점 전이면 null", example = "2026-11-20T15:08:04")
        LocalDateTime judgedAt,
        @Schema(description = "케이스 중 최댓값(ms). 채점 전이면 null", example = "21")
        Integer executionTimeMs,
        @Schema(description = "케이스 중 최댓값(KB). 채점 전이면 null", example = "14540")
        Integer memoryKb,
        @Schema(description = "케이스별 결과. 마감과 상관없이 비공개 케이스까지 나온다. 채점 전·FAILED면 빈 배열")
        List<MySubmissionDetailResponse.Testcase> testcases,
        @Schema(description = "자동 점수(100점 만점). 채점 전·FAILED면 null", example = "66.67")
        BigDecimal autoScore
) {
}

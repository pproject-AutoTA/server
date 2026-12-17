package com.autota.server.domain.submission.dto;

import com.autota.server.domain.problem.entity.JudgeMode;
import com.autota.server.domain.submission.entity.SubmissionStatus;
import com.autota.server.domain.submission.entity.Verdict;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 내 제출 상세. 값이 없는 필드도 빼지 않고 null로 내린다. */
public record MySubmissionDetailResponse(
        Long id,
        Long problemId,
        JudgeMode judgeMode,
        SubmissionStatus status,
        Verdict verdict,           // DONE이 아니면 null
        String code,
        LocalDateTime submittedAt,
        LocalDateTime judgedAt,    // 채점 전이면 null
        Integer executionTimeMs,   // 케이스 중 최댓값, 채점 전이면 null
        Integer memoryKb,          // 케이스 중 최댓값, 채점 전이면 null
        List<Testcase> testcases,  // 채점 전·FAILED면 빈 배열. 마감 전에는 공개 케이스만
        Integer hiddenPassed,      // 마감 후에는 null
        Integer hiddenTotal,       // 마감 후에는 null
        boolean flagged,           // Must에서는 항상 false
        BigDecimal score,          // 100점 만점. 공개 전이거나 채점이 끝나지 않았으면 null
        boolean scoreReleased      // 과제의 점수가 공개돼 있는지
) {
    public record Testcase(
            int no,
            @JsonProperty("isPublic")
            boolean isPublic,
            Verdict verdict,
            Integer timeMs,        // SKIPPED면 null
            String name,           // 테스트 함수 이름. STDIO면 null
            String input,          // PYTEST면 null
            String expectedOutput, // PYTEST면 null
            String actualOutput    // 1KB까지. PYTEST면 실패 메시지이고, 통과하면 빈 문자열
    ) {
    }
}

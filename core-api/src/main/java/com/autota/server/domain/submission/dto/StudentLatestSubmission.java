package com.autota.server.domain.submission.dto;

import com.autota.server.domain.submission.entity.SubmissionStatus;
import com.autota.server.domain.submission.entity.Verdict;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 한 문제에 한 학생이 낸 마지막 제출(성적 대상)과 그 점수.
 * verdict·passedCount·autoScore는 채점 전이면 null, finalScore는 조정한 적이 없으면 null.
 * tamperSuspected는 pytest 채점이 끝난 제출에만 있다.
 */
public record StudentLatestSubmission(
        Long studentId,
        Long id,
        SubmissionStatus status,
        Verdict verdict,
        Integer passedCount,
        Instant submittedAt,
        BigDecimal autoScore,
        BigDecimal finalScore,
        Boolean tamperSuspected
) {
}

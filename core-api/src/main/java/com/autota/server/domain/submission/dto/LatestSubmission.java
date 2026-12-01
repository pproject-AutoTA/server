package com.autota.server.domain.submission.dto;

import com.autota.server.domain.submission.entity.SubmissionStatus;
import com.autota.server.domain.submission.entity.Verdict;

import java.time.Instant;

/** 다른 도메인에 넘기는, 한 학생이 한 문제에 낸 마지막 제출(성적 대상). verdict·passedCount는 채점 전이면 null. */
public record LatestSubmission(
        Long problemId,
        Long id,
        SubmissionStatus status,
        Verdict verdict,
        Integer passedCount,
        Instant submittedAt
) {
}

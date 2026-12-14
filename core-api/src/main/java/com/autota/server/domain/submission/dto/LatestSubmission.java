package com.autota.server.domain.submission.dto;

import com.autota.server.domain.submission.entity.SubmissionStatus;
import com.autota.server.domain.submission.entity.Verdict;

import java.math.BigDecimal;
import java.time.Instant;

/** 다른 도메인에 넘기는, 한 학생이 한 문제에 낸 마지막 제출(성적 대상). verdict·passedCount는 채점 전이면 null.
 * score는 성적으로 쓰는 점수(조정했으면 조정 점수, 아니면 자동 점수)이고 채점이 끝나지 않았으면 null이다.
 * 공개 여부는 여기서 가리지 않는다. 받는 쪽이 과제의 공개 여부를 보고 가린다.
 */
public record LatestSubmission(
        Long problemId,
        Long id,
        SubmissionStatus status,
        Verdict verdict,
        Integer passedCount,
        Instant submittedAt,
        BigDecimal score
) {
}

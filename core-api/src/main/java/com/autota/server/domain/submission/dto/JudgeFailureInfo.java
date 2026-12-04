package com.autota.server.domain.submission.dto;

import java.time.Instant;

/** 다른 도메인에 넘기는 채점 실패 한 건. */
public record JudgeFailureInfo(
        Long submissionId,
        Long problemId,
        Instant failedAt,
        String reason,
        int retryCount
) {
}

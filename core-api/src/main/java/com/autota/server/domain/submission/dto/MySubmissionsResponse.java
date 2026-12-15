package com.autota.server.domain.submission.dto;

import com.autota.server.domain.submission.entity.SubmissionStatus;
import com.autota.server.domain.submission.entity.Verdict;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record MySubmissionsResponse(
        long id,
        SubmissionStatus status,
        Verdict verdict,     // 채점 전이면 null
        Integer passedCount, // 채점 전이면 null
        int totalCount,
        LocalDateTime submittedAt,
        @JsonProperty("isLatest")
        boolean isLatest,
        BigDecimal score     // 100점 만점. 공개 전이거나 채점이 끝나지 않았으면 null
) {
}

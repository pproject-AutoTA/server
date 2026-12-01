package com.autota.server.domain.submission.dto;

import com.autota.server.domain.submission.entity.SubmissionStatus;

import java.time.LocalDateTime;

public record SubmitResponse(
        Long id,
        Long problemId,
        SubmissionStatus status,
        LocalDateTime submittedAt
) {
}

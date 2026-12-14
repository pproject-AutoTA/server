package com.autota.server.domain.run.dto;

import com.autota.server.domain.run.entity.RunStatus;

import java.time.LocalDateTime;

/** 코드 실행 접수 응답. id로 결과를 조회한다. */
public record RunResponse(
        Long id,
        Long problemId,
        RunStatus status,
        LocalDateTime requestedAt
) {
}

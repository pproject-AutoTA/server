package com.autota.server.domain.assignment.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Future;

import java.time.LocalDateTime;

public record ScoreReleaseRequest(
        // 형식은 과제 생성의 dueAt과 같다(ProfessorAssignmentRequest). 지난 시각은 저장되는 순간 공개라 받지 않는다.
        @Future(message = "공개 시각은 현재 이후여야 합니다")
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss", lenient = OptBoolean.FALSE)
        @Schema(description = "공개할 시각. 한국 시간, 마감 뒤. 생략하거나 null이면 바로 공개", example = "2026-12-21T09:00:00")
        LocalDateTime releaseAt
) {
    /**
     * 모르는 키는 400. 전역 설정은 모르는 필드를 무시해서 "releasAt" 같은 오타가 releaseAt 없음, 곧 되돌릴 수 없는 즉시 공개가 된다.
     * (@JsonIgnoreProperties(ignoreUnknown = false)는 전역 설정을 이기지 못한다.)
     */
    @JsonAnySetter
    void rejectUnknown(String key, Object value) {
        throw new IllegalArgumentException("모르는 필드: " + key);
    }
}

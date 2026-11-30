package com.autota.server.domain.assignment.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

public record ProfessorAssignmentRequest(
        @NotBlank(message = "과제명은 필수입니다")
        @Size(max = 100, message = "과제명은 100자 이하여야 합니다")
        String title,

        @NotNull(message = "마감 시각은 필수입니다")
        @Future(message = "마감 시각은 현재 이후여야 합니다")
        // 명세 형식만 받는다. 기본 파서는 끝의 Z를 떼고 받아 9시간 어긋난다.
        // uuuu + lenient 끔: 패턴만 주면 2월 30일을 28일로 보정해 받는다.
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss", lenient = OptBoolean.FALSE)
        LocalDateTime dueAt
) {
}

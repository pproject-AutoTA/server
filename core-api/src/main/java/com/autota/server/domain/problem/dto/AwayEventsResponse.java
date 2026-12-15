package com.autota.server.domain.problem.dto;

import com.autota.server.domain.problem.entity.AwayEventType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/** 화면 이탈 기록 조회(교수). 학생 한 명의 기록과 그 집계다. */
@Schema(description = "학생 한 명의 화면 이탈 기록")
public record AwayEventsResponse(
        @Schema(example = "10")
        Long studentId,
        @Schema(example = "김학생")
        String studentName,
        @Schema(description = "학번. 없으면 null", example = "20230001")
        String studentNo,
        @Schema(description = "이탈 횟수. 복귀는 세지 않고 1초 안에 겹친 이탈은 한 번이다. 최대 100", example = "3")
        int awayCount,
        @Schema(description = "복귀가 기록된 이탈의 길이 합(ms)", example = "42000")
        long awayMs,
        @Schema(description = "복귀 기록 없이 끝난 이탈 수. 길이를 알 수 없어 awayMs에 들어가지 않는다", example = "1")
        int openAwayCount,
        @Schema(description = "이탈이 상한(100회)에 닿았는지. true면 그 뒤의 이탈은 events에 없다", example = "false")
        boolean capped,
        @Schema(description = "마지막 이탈 시각. 한국 시간. 상한을 넘어 저장하지 않은 이탈도 반영한다",
                example = "2026-12-20T14:03:21")
        LocalDateTime lastAwayAt,
        @Schema(description = "저장된 기록. 시간순")
        List<Event> events
) {
    @Schema(name = "AwayEvent")
    public record Event(
            @Schema(description = "FULLSCREEN_EXIT·TAB_HIDDEN·WINDOW_BLUR는 이탈, RETURN은 복귀", example = "TAB_HIDDEN")
            AwayEventType type,
            @Schema(description = "서버가 받은 시각. 한국 시간", example = "2026-12-20T14:03:21")
            LocalDateTime occurredAt
    ) {
    }
}

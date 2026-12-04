package com.autota.server.domain.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** 시스템 운영 현황. */
public record StatusResponse(
        List<Queue> queues,
        Workers workers,
        @Schema(description = "오늘 채점 완료 수", example = "1284")
        int todayJudged,
        @Schema(description = "최근 1시간 평균 채점 시간(제출 → 완료). 최근 1시간 채점이 없으면 null", example = "3800")
        Integer avgJudgeTimeMs
) {
    @Schema(name = "QueueStatus", description = "큐별 메시지 수")
    public record Queue(
            @Schema(example = "judge.queue")
            String name,
            @Schema(description = "대기 중 메시지 수", example = "12")
            int ready,
            /** AMQP passive declare로는 알 수 없어 항상 null */
            @Schema(description = "처리 중 메시지 수. 지금은 항상 null")
            Integer unacked
    ) {
    }

    @Schema(name = "WorkerStatus", description = "워커(소비자) 수")
    public record Workers(
            @Schema(example = "2")
            int judge,
            @Schema(example = "1")
            int lint
    ) {
    }
}

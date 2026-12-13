package com.autota.server.domain.problem.dto;

import com.autota.server.domain.problem.entity.AwayEventType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** 화면 이탈 기록 요청. 시각은 받지 않는다(서버가 받은 시각을 쓴다). */
public record AwayEventRequest(
        @NotNull(message = "기록 종류는 필수입니다")
        @Schema(description = "기록 종류. 화면을 벗어났으면 FULLSCREEN_EXIT·TAB_HIDDEN·WINDOW_BLUR, 돌아왔으면 RETURN",
                example = "TAB_HIDDEN")
        AwayEventType type
) {
}

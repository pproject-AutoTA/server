package com.autota.server.domain.submission.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** 의심 라벨(PROC-05). 참고 정보라 판정과 점수에 쓰지 않는다. 학생에게는 내리지 않는다. */
public record SuspicionLabel(
        @Schema(description = "NO_LOG: 과정 기록이 없거나 보고한 코드 길이가 실제와 다름, BULK_INSERT: 한 번에 많이 입력함, "
                + "LOW_EDIT: 고친 흔적이 거의 없음, TOO_FAST: 입력 시간이 지나치게 짧음", example = "BULK_INSERT")
        Code code,
        @Schema(description = "근거 수치를 담은 문장", example = "412자 중 380자가 한 번에 입력됨")
        String detail
) {
    /** 순서는 명세의 표와 같다. 화면 이탈(AWAY)은 아직 붙이지 않는다. */
    public enum Code {
        NO_LOG, BULK_INSERT, LOW_EDIT, TOO_FAST
    }
}

package com.autota.server.domain.submission.messaging;

import java.time.Instant;

/**
 * result.queue로 오는 채점 시작 알림. 필드는 contracts/judge-started.schema.json과 같다.
 * 계약을 어긴 메시지는 역직렬화에서 실패한다.
 */
public record JudgeStarted(
        Long submissionId,
        Integer attempt,
        String workerId,
        Instant startedAt // 큐 메시지는 UTC(ISO-8601)
) {
    public JudgeStarted {
        if (submissionId == null) {
            throw new IllegalArgumentException("submissionId가 없는 JudgeStarted");
        }
    }
}

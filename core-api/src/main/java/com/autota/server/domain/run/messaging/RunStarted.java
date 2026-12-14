package com.autota.server.domain.run.messaging;

import java.time.Instant;

/**
 * run.result.queue로 오는 실행 시작 알림. 필드는 contracts/run-started.schema.json과 같다.
 * 계약을 어긴 메시지는 역직렬화에서 실패한다.
 */
public record RunStarted(
        Long runId,
        String workerId,
        Instant startedAt // 큐 메시지는 UTC(ISO-8601)
) {
    public RunStarted {
        if (runId == null) {
            throw new IllegalArgumentException("runId가 없는 RunStarted");
        }
    }
}

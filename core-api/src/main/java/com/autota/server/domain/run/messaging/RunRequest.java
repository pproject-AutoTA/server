package com.autota.server.domain.run.messaging;

import java.time.Instant;
import java.util.List;

/** run.queue로 보내는 코드 실행 요청. 필드는 contracts/run-request.schema.json과 같아야 한다. */
public record RunRequest(
        Long runId,
        Long problemId,
        String language,
        String code,
        int cpuTimeLimitMs,
        int memoryLimitMb,
        List<Testcase> testcases, // 공개 케이스만 싣는다
        Instant requestedAt // 큐 메시지는 UTC(ISO-8601)
) {
    public static final String LANGUAGE = "python3.12";

    public record Testcase(int no, String input, String expectedOutput) {
    }
}

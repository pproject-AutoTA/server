package com.autota.server.domain.run.messaging;

import com.autota.server.domain.submission.entity.Verdict;

import java.time.Instant;
import java.util.List;

/**
 * run.result.queue로 오는 실행 결과. 필드는 contracts/run-result.schema.json과 같다.
 * DONE이면 cases가, FAILED면 error가 있어야 한다. 계약을 어긴 메시지는 역직렬화에서 실패한다.
 */
public record RunResult(
        Long runId,
        Status status,
        String workerId,
        Instant finishedAt, // 큐 메시지는 UTC(ISO-8601)
        List<Case> cases,
        Error error
) {
    public RunResult {
        boolean valid = runId != null && status != null && finishedAt != null
                && (status == Status.DONE ? cases != null && !cases.isEmpty() : error != null);
        if (!valid) {
            throw new IllegalArgumentException("계약을 어긴 RunResult");
        }
    }

    public enum Status {
        DONE, FAILED
    }

    /** 케이스 하나의 결과. SKIPPED면 측정값·출력·표준 에러가 없다. */
    public record Case(Integer no, Verdict verdict, Integer cpuTimeMs, Integer memoryKb, String actualOutput,
                       String stderr) {
        public Case {
            if (no == null || verdict == null) {
                throw new IllegalArgumentException("계약을 어긴 케이스 결과");
            }
        }
    }

    /** 실행 자체가 안 된 이유. 학생에게는 보여 주지 않고 로그에만 남긴다. */
    public record Error(String code, String message) {
    }
}

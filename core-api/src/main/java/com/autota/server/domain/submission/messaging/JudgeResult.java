package com.autota.server.domain.submission.messaging;

import com.autota.server.domain.submission.entity.Verdict;

import java.time.Instant;
import java.util.List;

/**
 * result.queue로 오는 채점 결과. 필드는 contracts/judge-result.schema.json과 같다.
 * DONE이면 verdict·cases가, FAILED면 error가 있어야 한다. 계약을 어긴 메시지는 역직렬화에서 실패한다.
 */
public record JudgeResult(
        Long submissionId,
        Status status,
        Integer attempt,
        String workerId,
        Instant judgedAt, // 큐 메시지는 UTC(ISO-8601)
        Verdict verdict,
        List<Case> cases,
        Boolean tamperSuspected, // pytest 채점의 DONE에만 온다. 확인하지 못했으면 없다
        Error error
) {
    public JudgeResult {
        boolean valid = submissionId != null && status != null && attempt != null && judgedAt != null
                && (status == Status.DONE ? verdict != null && cases != null && !cases.isEmpty() : error != null);
        if (!valid) {
            throw new IllegalArgumentException("계약을 어긴 JudgeResult");
        }
    }

    public enum Status {
        DONE, FAILED
    }

    /** 케이스 하나의 결과. SKIPPED면 측정값과 출력이 없다. */
    public record Case(Integer no, Verdict verdict, Integer cpuTimeMs, Integer memoryKb, String actualOutput) {
        public Case {
            if (no == null || verdict == null) {
                throw new IllegalArgumentException("계약을 어긴 케이스 결과");
            }
        }
    }

    /** 채점 자체가 안 된 이유. code는 RUNNER_ERROR, IMAGE_NOT_FOUND 등 계약의 목록이다. */
    public record Error(String code, String message) {
    }
}

package com.autota.judge.message;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/**
 * 채점 결과. 원본은 contracts/judge-result.schema.json.
 * DONE이면 verdict와 cases만, FAILED면 error만 싣는다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record JudgeResult(
        long submissionId,
        Status status,
        int attempt,
        String workerId,
        Instant judgedAt,
        Verdict verdict,
        List<CaseResult> cases,
        Error error
) {

    public static final String TYPE = "JudgeResult";
    private static final int ERROR_MESSAGE_MAX = 2000;

    public enum Status {
        DONE, FAILED
    }

    public enum ErrorCode {
        /** 컨테이너를 만들거나 실행하지 못함 */
        RUNNER_ERROR,
        /** 채점 이미지 없음 */
        IMAGE_NOT_FOUND,
        /** Job이 제한 시간 안에 시작하지 못함 (KubernetesRunner) */
        SCHEDULE_TIMEOUT,
        /** 그 외 워커 예외 */
        INTERNAL
    }

    public record Error(ErrorCode code, String message) {
    }

    public static JudgeResult done(long submissionId, int attempt, String workerId, Instant judgedAt,
                                   Verdict verdict, List<CaseResult> cases) {
        return new JudgeResult(submissionId, Status.DONE, attempt, workerId, judgedAt, verdict,
                cases.stream().map(CaseResult::withoutStderr).toList(), null);
    }

    public static JudgeResult failed(long submissionId, int attempt, String workerId, Instant judgedAt,
                                     ErrorCode code, String message) {
        String text = message == null ? "" : message;
        if (text.length() > ERROR_MESSAGE_MAX) {
            text = text.substring(0, ERROR_MESSAGE_MAX);
        }
        return new JudgeResult(submissionId, Status.FAILED, attempt, workerId, judgedAt, null, null,
                new Error(code, text));
    }
}

package com.autota.judge.message;

import com.autota.judge.message.JudgeResult.Error;
import com.autota.judge.message.JudgeResult.ErrorCode;
import com.autota.judge.message.JudgeResult.Status;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/**
 * 코드 실행 결과. 원본은 contracts/run-result.schema.json.
 * DONE이면 cases만, FAILED면 error만 싣는다. 실행은 재시도하지 않아 attempt가 없고, 전체 판정도 없다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RunResult(
        long runId,
        Status status,
        String workerId,
        Instant finishedAt,
        List<CaseResult> cases,
        Error error
) {

    public static final String TYPE = "RunResult";
    private static final int ERROR_MESSAGE_MAX = 2000;

    public static RunResult done(long runId, String workerId, Instant finishedAt, List<CaseResult> cases) {
        return new RunResult(runId, Status.DONE, workerId, finishedAt, cases, null);
    }

    public static RunResult failed(long runId, String workerId, Instant finishedAt, ErrorCode code, String message) {
        String text = message == null ? "" : message;
        if (text.length() > ERROR_MESSAGE_MAX) {
            text = text.substring(0, ERROR_MESSAGE_MAX);
        }
        return new RunResult(runId, Status.FAILED, workerId, finishedAt, null, new Error(code, text));
    }
}

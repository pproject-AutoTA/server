package com.autota.judge.runner;

import com.autota.judge.message.JudgeResult.ErrorCode;

/**
 * 채점 자체가 안 된 경우. 학생 코드의 RE·TLE·MLE는 여기 해당하지 않는다(contracts/README.md 실패 처리).
 */
public class RunnerException extends Exception {

    private final ErrorCode code;
    private final boolean retryable;

    private RunnerException(ErrorCode code, String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.retryable = retryable;
    }

    /** 다시 시도하면 될 수도 있는 실패. */
    public static RunnerException retryable(ErrorCode code, String message) {
        return new RunnerException(code, message, true, null);
    }

    public static RunnerException retryable(ErrorCode code, String message, Throwable cause) {
        return new RunnerException(code, message, true, cause);
    }

    /** 다시 해도 같은 결과가 나오는 실패. 바로 FAILED로 보낸다. */
    public static RunnerException permanent(ErrorCode code, String message) {
        return new RunnerException(code, message, false, null);
    }

    public ErrorCode code() {
        return code;
    }

    public boolean retryable() {
        return retryable;
    }
}

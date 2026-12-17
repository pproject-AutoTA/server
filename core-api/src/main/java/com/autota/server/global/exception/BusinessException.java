package com.autota.server.global.exception;

import com.autota.server.global.common.ApiErrorResponse;

import java.util.List;

public class BusinessException extends RuntimeException {
    private final ErrorCode errorCode;
    private final List<ApiErrorResponse.FieldError> errors;

    public BusinessException(ErrorCode errorCode) {
        this(errorCode, null);
    }

    /** 서비스에서만 알 수 있는 입력 오류를 필드별 사유와 함께 알린다. */
    public BusinessException(ErrorCode errorCode, List<ApiErrorResponse.FieldError> errors) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
        this.errors = errors;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    /** 필드별 사유. 없으면 null. */
    public List<ApiErrorResponse.FieldError> getErrors() {
        return errors;
    }
}

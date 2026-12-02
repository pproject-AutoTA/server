package com.autota.server.global.swagger;

import com.autota.server.global.exception.ErrorCode;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 이 API가 내는 에러 코드. Swagger에 상태 코드별 응답 예시로 나온다.
 * 400(검증 실패), 401, 403은 자동으로 붙으므로 적지 않는다.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ApiException {
    ErrorCode[] value();
}

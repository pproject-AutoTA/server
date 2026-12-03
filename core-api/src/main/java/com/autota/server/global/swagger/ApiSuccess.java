package com.autota.server.global.swagger;

import org.springframework.http.HttpStatus;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 성공 상태가 200이 아닐 때 붙인다.
 * 상태는 ApiResponse.created()처럼 반환값으로 정해져서 Swagger가 알지 못한다.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ApiSuccess {
    HttpStatus value();
}

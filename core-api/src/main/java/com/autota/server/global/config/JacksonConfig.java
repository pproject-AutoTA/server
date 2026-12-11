package com.autota.server.global.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.ext.javatime.ser.LocalDateTimeSerializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.LogicalType;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 응답의 시각을 명세 형식(2026-11-21T23:59:00, 초까지·오프셋 없음)으로 고정한다.
 * 서버가 만든 시각(createdAt 등)에는 초 아래 값이 있어서, 그대로 두면 소수점이 붙어 나간다.
 * 시각의 요청 파싱에는 영향이 없다.
 */
@Configuration
public class JacksonConfig {
    private static final DateTimeFormatter RESPONSE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    @Bean
    public JsonMapperBuilderCustomizer localDateTimeResponseFormat() {
        return builder -> builder.addModule(
                new SimpleModule().addSerializer(LocalDateTime.class, new LocalDateTimeSerializer(RESPONSE_FORMAT)));
    }

    /** 요청의 Boolean 자리에는 true·false만 받는다. 기본값은 "true"와 1도 받아 준다(명세: Boolean이 아니면 400). */
    @Bean
    public JsonMapperBuilderCustomizer strictBoolean() {
        return builder -> builder.withCoercionConfig(LogicalType.Boolean, config -> config
                .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail));
    }
}

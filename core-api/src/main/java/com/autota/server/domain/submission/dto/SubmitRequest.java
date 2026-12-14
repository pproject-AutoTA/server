package com.autota.server.domain.submission.dto;

import com.autota.server.domain.submission.entity.SubmissionActivity;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.stream.LongStream;

/** 64KB 상한은 바이트 기준이고 에러 코드가 달라(SUBMISSION-004) 서비스에서 검사한다. */
public record SubmitRequest(
        @NotBlank(message = "코드는 필수입니다")
        String code,
        // 과정 기록 때문에 제출을 놓치게 하지 않으려고 형식을 정하지 않고 받는다. 값 하나가 틀려도 본문 전체가 거부되지 않는다.
        @Schema(implementation = SubmissionActivityResponse.Activity.class,
                description = "과정 기록(선택). 과정 기록 수집을 켠 과제에서 보낸다. 여덟 값이 모두 있어야 하고 숫자는 0 이상이다. "
                        + "없거나 읽을 수 없으면 버리고 제출은 받는다")
        JsonNode activity
) {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    /** 과정 기록을 읽는다. 값이 빠졌거나 읽을 수 없으면 통째로 버린다(null). */
    public SubmissionActivity toActivity() {
        if (activity == null || !activity.isObject()) {
            return null;
        }
        Instant openedAt = openedAt();
        long activeMs = count("activeMs", Long.MAX_VALUE);
        long inserted = count("insertedChars", Integer.MAX_VALUE);
        long deleted = count("deletedChars", Integer.MAX_VALUE);
        long maxInsert = count("maxInsertChars", Integer.MAX_VALUE);
        long pasteAttempts = count("pasteAttempts", Integer.MAX_VALUE);
        long pasted = count("pastedChars", Integer.MAX_VALUE);
        long finalLength = count("finalCodeLength", Integer.MAX_VALUE);
        if (openedAt == null
                || LongStream.of(activeMs, inserted, deleted, maxInsert, pasteAttempts, pasted, finalLength)
                        .anyMatch(n -> n < 0)) {
            return null;
        }
        return new SubmissionActivity(openedAt, activeMs, (int) inserted, (int) deleted, (int) maxInsert,
                (int) pasteAttempts, (int) pasted, (int) finalLength);
    }

    /** 0 이상 max 이하의 수. 소수로 오면 소수점 아래를 버린다. 숫자가 아니거나 범위를 벗어나면 -1. */
    private long count(String field, long max) {
        // 숫자가 아니거나(없음, null, 문자열) double로 읽혀 무한대가 된 수면 비어 있다
        BigDecimal number = activity.path(field).decimalValueOpt().orElse(null);
        return number != null && number.signum() >= 0 && number.compareTo(BigDecimal.valueOf(max)) <= 0
                ? number.longValue() : -1;
    }

    /** ISO-8601 시각. 오프셋이 없으면 공통 규칙대로 한국 시간으로 읽는다. 읽을 수 없으면 null. */
    private Instant openedAt() {
        JsonNode value = activity.get("openedAt");
        if (value == null || !value.isString()) {
            return null;
        }
        try {
            // 브라우저의 toISOString()은 UTC에 Z를 붙인다. 둘 다 받는다.
            TemporalAccessor parsed = DateTimeFormatter.ISO_DATE_TIME
                    .parseBest(value.stringValue(), OffsetDateTime::from, LocalDateTime::from);
            OffsetDateTime at = parsed instanceof OffsetDateTime offset
                    ? offset
                    : ((LocalDateTime) parsed).atZone(SEOUL).toOffsetDateTime();
            // 기기 시계가 낼 수 없는 연도는 DB에 넣지 않는다
            return at.getYear() >= 1970 && at.getYear() <= 9999 ? at.toInstant() : null;
        } catch (DateTimeException e) {
            return null;
        }
    }
}

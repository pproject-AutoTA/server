package com.autota.server.domain.submission.messaging;

import com.autota.server.domain.problem.entity.JudgeMode;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** judge.queue로 보내는 채점 요청. 필드는 contracts/judge-request.schema.json과 같아야 한다. */
public record JudgeRequest(
        Long submissionId,
        Long problemId,
        String language,
        String code,
        int cpuTimeLimitMs,
        int memoryLimitMb,
        List<Testcase> testcases,
        Instant requestedAt, // 큐 메시지는 UTC(ISO-8601)
        JudgeMode judgeMode,
        String publicTestCode, // PYTEST가 아니면 null. 아래 hiddenTestCode도 같다
        String hiddenTestCode
) {
    public static final String LANGUAGE = "python3.12";

    /** PYTEST면 name이 테스트 함수 이름이고 입력과 기대 출력이 없다. 계약에서는 필수라 빈 문자열로 싣는다. */
    public record Testcase(int no, String input, String expectedOutput, String name,
                           @JsonProperty("isPublic") boolean isPublic) {
        public Testcase {
            input = Objects.requireNonNullElse(input, "");
            expectedOutput = Objects.requireNonNullElse(expectedOutput, "");
        }
    }
}

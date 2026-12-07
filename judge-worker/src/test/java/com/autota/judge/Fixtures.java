package com.autota.judge;

import com.autota.judge.message.JudgeRequest;
import com.autota.judge.message.JudgeRequest.Testcase;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

/** 테스트에서 같이 쓰는 값. */
public final class Fixtures {

    public static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private Fixtures() {
    }

    /** 케이스 번호만 다른 요청. 입력과 기대 출력은 비워 둔다. */
    public static JudgeRequest request(int... caseNumbers) {
        List<Testcase> testcases = IntStream.of(caseNumbers).mapToObj(no -> new Testcase(no, "", "")).toList();
        return request("print()", 1000, 64, testcases);
    }

    public static JudgeRequest request(String code, int cpuTimeLimitMs, int memoryLimitMb, List<Testcase> testcases) {
        return new JudgeRequest(342L, 12L, JudgeRequest.LANGUAGE_PYTHON, code, cpuTimeLimitMs, memoryLimitMb,
                testcases, Instant.parse("2026-11-20T06:08:00Z"));
    }

    public static byte[] json(Object value) {
        return MAPPER.writeValueAsBytes(value);
    }
}

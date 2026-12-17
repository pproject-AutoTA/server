package com.autota.judge.message;

import java.time.Instant;
import java.util.List;

/**
 * core-api가 run.queue에 넣는 코드 실행 요청(SUB-08). 원본은 contracts/run-request.schema.json.
 * 채점 컨테이너가 읽는 필드는 JudgeRequest와 같아서 본문을 그대로 넘긴다.
 */
public record RunRequest(
        Long runId,
        Long problemId,
        String language,
        String code,
        Integer cpuTimeLimitMs,
        Integer memoryLimitMb,
        List<JudgeRequest.Testcase> testcases,
        Instant requestedAt
) {

    /** 계약을 어긴 곳을 찾는다. 문제없으면 null. */
    public String violation() {
        if (runId == null || runId < 1) {
            return "runId가 없거나 1보다 작다";
        }
        return toJudgeRequest().violation();
    }

    /** 실행기는 JudgeRequest를 받는다. 자원 상한과 케이스 수만 읽으므로 식별자 자리에 runId를 넣어 넘긴다. */
    public JudgeRequest toJudgeRequest() {
        return new JudgeRequest(runId, problemId, language, code, cpuTimeLimitMs, memoryLimitMb, testcases,
                requestedAt, null, null, null);
    }
}

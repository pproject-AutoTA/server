package com.autota.judge.message;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * core-api가 judge.queue에 넣는 채점 요청. 원본은 contracts/judge-request.schema.json.
 * 본문은 채점 컨테이너에 그대로 넘기므로, 여기서는 워커가 쓰는 값과 필수 필드 검사만 한다.
 */
public record JudgeRequest(
        Long submissionId,
        Long problemId,
        String language,
        String code,
        Integer cpuTimeLimitMs,
        Integer memoryLimitMb,
        List<Testcase> testcases,
        Instant requestedAt,
        String judgeMode,
        String publicTestCode,
        String hiddenTestCode
) {

    public static final String LANGUAGE_PYTHON = "python3.12";

    private static final String MODE_STDIO = "STDIO";
    private static final String MODE_PYTEST = "PYTEST";

    /** name과 isPublic은 PYTEST에만 있다. 테스트 함수 이름과, 그 함수가 공개 테스트 파일에 있는지다. */
    public record Testcase(Integer no, String input, String expectedOutput, String name, Boolean isPublic) {

        public Testcase(Integer no, String input, String expectedOutput) {
            this(no, input, expectedOutput, null, null);
        }
    }

    /** pytest로 채점하는 요청인지. judgeMode가 없는 요청은 표준 입출력 채점이다. */
    public boolean pytest() {
        return MODE_PYTEST.equals(judgeMode);
    }

    /** 계약을 어긴 곳을 찾는다. 문제없으면 null. 어긴 요청은 재시도해도 같으므로 버린다. */
    public String violation() {
        if (submissionId == null || submissionId < 1) {
            return "submissionId가 없거나 1보다 작다";
        }
        if (problemId == null || code == null || requestedAt == null) {
            return "필수 필드(problemId, code, requestedAt)가 빠졌다";
        }
        if (!LANGUAGE_PYTHON.equals(language)) {
            return "지원하지 않는 language: " + language;
        }
        if (cpuTimeLimitMs == null || cpuTimeLimitMs < 100 || cpuTimeLimitMs > 10_000) {
            return "cpuTimeLimitMs는 100~10000이어야 한다";
        }
        if (memoryLimitMb == null || memoryLimitMb < 32 || memoryLimitMb > 512) {
            return "memoryLimitMb는 32~512여야 한다";
        }
        if (judgeMode != null && !judgeMode.equals(MODE_STDIO) && !pytest()) {
            return "모르는 judgeMode: " + judgeMode;
        }
        if (testcases == null || testcases.isEmpty()) {
            return "testcases가 비었다";
        }
        Set<Integer> seen = new HashSet<>();
        for (Testcase testcase : testcases) {
            if (testcase == null || testcase.no() == null || testcase.no() < 1
                    || testcase.input() == null || testcase.expectedOutput() == null) {
                return "testcases 원소에 no, input, expectedOutput이 있어야 한다";
            }
            if (pytest() && (testcase.name() == null || testcase.isPublic() == null
                    || (testcase.isPublic() ? publicTestCode : hiddenTestCode) == null)) {
                return "PYTEST의 testcases 원소에 name, isPublic과 그쪽 테스트 코드가 있어야 한다";
            }
            if (!seen.add(testcase.no())) {
                return "testcases의 no가 겹친다: " + testcase.no();
            }
        }
        return null;
    }

    /** 케이스 번호를 실행 순서(오름차순)로 돌려준다. */
    public List<Integer> caseNumbers() {
        return testcases.stream().map(Testcase::no).sorted().toList();
    }
}

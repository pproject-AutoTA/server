package com.autota.judge.message;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 케이스 하나의 결과. 채점 컨테이너가 표준 출력에 쓰는 한 줄과 모양이 같다.
 * 실행하지 못한 케이스는 측정값과 출력을 넣지 않는다.
 *
 * @param stderr 학생 코드의 표준 에러 끝부분. 코드 실행 결과(RunResult)에만 싣는다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CaseResult(Integer no, Verdict verdict, Integer cpuTimeMs, Integer memoryKb, String actualOutput,
                         String stderr) {

    public CaseResult(Integer no, Verdict verdict, Integer cpuTimeMs, Integer memoryKb, String actualOutput) {
        this(no, verdict, cpuTimeMs, memoryKb, actualOutput, null);
    }

    public static CaseResult withoutMeasure(int no, Verdict verdict) {
        return new CaseResult(no, verdict, null, null, null, null);
    }

    /** 제출 채점 결과에는 표준 에러를 싣지 않는다. 비공개 케이스의 입력이 에러 메시지로 샐 수 있다. */
    public CaseResult withoutStderr() {
        return stderr == null ? this : new CaseResult(no, verdict, cpuTimeMs, memoryKb, actualOutput, null);
    }
}

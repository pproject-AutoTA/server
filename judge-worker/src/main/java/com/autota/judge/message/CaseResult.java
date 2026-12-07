package com.autota.judge.message;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 케이스 하나의 결과. 채점 컨테이너가 표준 출력에 쓰는 한 줄과 모양이 같다.
 * 실행하지 못한 케이스는 측정값과 출력을 넣지 않는다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CaseResult(Integer no, Verdict verdict, Integer cpuTimeMs, Integer memoryKb, String actualOutput) {

    public static CaseResult withoutMeasure(int no, Verdict verdict) {
        return new CaseResult(no, verdict, null, null, null);
    }
}

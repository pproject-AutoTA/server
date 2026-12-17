package com.autota.judge.runner;

import com.autota.judge.message.JudgeRequest;

import java.time.Duration;

/** 채점 컨테이너에 거는 상한. 두 실행기가 같은 값을 쓴다. */
final class RunLimits {

    /** 컨테이너 메모리 상한에 얹는 값(MB). 요청 파싱과 메모리 감시 간격의 틈을 받는다. */
    static final int MEMORY_OVERHEAD_MB = 256;
    /** 실행 스크립트의 벽시계 상한과 같은 식이다: 제한 × 3 + 2초 (judge-image/run.py). */
    private static final int WALL_FACTOR = 3;
    private static final Duration WALL_EXTRA = Duration.ofSeconds(2);
    /** 케이스 결과 한 줄은 수십 KB까지다(출력 1KB, 코드 실행은 표준 에러 4KB가 JSON으로 늘어난다). 이보다 길면 정상 출력이 아니다. */
    static final int STDOUT_LIMIT = 16 << 20;

    private RunLimits() {
    }

    /** 컨테이너 메모리 상한(MB). 문제의 제한에 여유를 더한다(judge-image/README.md). */
    static int memoryMb(JudgeRequest request) {
        return request.memoryLimitMb() + MEMORY_OVERHEAD_MB;
    }

    /** 모든 케이스가 벽시계 상한까지 가는 최악의 경우에 여유를 더한 시간. */
    static Duration timeout(JudgeRequest request, Duration margin) {
        Duration perCase = Duration.ofMillis((long) request.cpuTimeLimitMs() * WALL_FACTOR).plus(WALL_EXTRA);
        // pytest 채점은 변조를 확인하느라 케이스 하나를 한 번 더 돌린다.
        int runs = request.testcases().size() + (request.pytest() ? 1 : 0);
        return perCase.multipliedBy(runs).plus(margin);
    }
}

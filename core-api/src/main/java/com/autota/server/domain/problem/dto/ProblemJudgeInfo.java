package com.autota.server.domain.problem.dto;

import java.util.List;

/** 다른 도메인(submission)에 넘기는 채점용 문제 정보. testcases는 공개+비공개 전부, 문제 안 순서대로. */
public record ProblemJudgeInfo(
        Long assignmentId,
        boolean allowResubmit,
        int cpuTimeLimitMs,
        int memoryLimitMb,
        List<Testcase> testcases
) {
    public record Testcase(Long id, int no, boolean isPublic, String input, String expectedOutput) {
    }
}

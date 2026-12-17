package com.autota.server.domain.problem.dto;

import com.autota.server.domain.problem.entity.JudgeMode;

import java.util.List;

/** 다른 도메인(submission)에 넘기는 채점용 문제 정보. testcases는 공개+비공개 전부, 문제 안 순서대로. */
public record ProblemJudgeInfo(
        Long assignmentId,
        boolean allowResubmit,
        int cpuTimeLimitMs,
        int memoryLimitMb,
        JudgeMode judgeMode,
        String publicTestCode,
        String hiddenTestCode,
        List<Testcase> testcases
) {
    /** PYTEST면 name이 테스트 함수 이름이고 input·expectedOutput이 null, STDIO면 name이 null이다. */
    public record Testcase(Long id, int no, boolean isPublic, String name, String input, String expectedOutput) {
    }
}

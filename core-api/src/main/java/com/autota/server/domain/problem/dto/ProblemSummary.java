package com.autota.server.domain.problem.dto;

/** 다른 도메인에 넘기는 문제 요약(과제·문제 목록용). testcaseCount는 공개+비공개 합계. */
public record ProblemSummary(Long id, Long assignmentId, String title, boolean resubmitAllowed, long testcaseCount) {
}

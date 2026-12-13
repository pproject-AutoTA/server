package com.autota.server.domain.user.dto;

/** 다른 도메인에 넘기는 사용자 요약. studentNo는 학생만 있다. */
public record UserSummary(Long id, String name, String studentNo) {
}

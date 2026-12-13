package com.autota.server.domain.assignment.dto;

import java.time.LocalDateTime;

/** 다른 도메인에 넘기는 과제 정보. 엔티티는 도메인 밖으로 내보내지 않는다. dueAt은 Asia/Seoul 기준. */
public record AssignmentInfo(Long courseId, LocalDateTime dueAt,
                             boolean fullscreenRequired, boolean pasteBlocked, boolean activityLogged) {
}

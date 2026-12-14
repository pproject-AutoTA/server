package com.autota.server.domain.run.entity;

/** 코드 실행 진행 상태. API에도 같은 값으로 나간다. FAILED는 실행 시스템의 실패이고 학생 코드의 에러가 아니다. */
public enum RunStatus {
    PENDING, RUNNING, DONE, FAILED
}

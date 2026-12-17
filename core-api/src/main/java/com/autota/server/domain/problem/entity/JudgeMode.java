package com.autota.server.domain.problem.entity;

/** 채점 방식. 이름이 API 값이자 채점 요청 메시지의 judgeMode다. */
public enum JudgeMode {
    /** 표준 입력을 주고 표준 출력을 기대 출력과 비교한다. */
    STDIO,
    /** 교수가 올린 pytest 파일의 테스트 함수를 하나씩 실행한다(PROB-09). */
    PYTEST
}

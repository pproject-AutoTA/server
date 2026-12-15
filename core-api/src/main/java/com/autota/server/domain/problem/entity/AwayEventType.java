package com.autota.server.domain.problem.entity;

import com.fasterxml.jackson.annotation.JsonCreator;

/** 화면 이탈 기록의 종류(PROC-08). RETURN만 복귀이고 나머지는 이탈이다. */
public enum AwayEventType {
    /** 전체화면이 풀렸다. */
    FULLSCREEN_EXIT,
    /** 탭이 가려졌다(다른 탭·최소화). */
    TAB_HIDDEN,
    /** 탭은 보이지만 창이 포커스를 잃었다(다른 창·다른 모니터). */
    WINDOW_BLUR,
    /** 전체화면·탭·포커스가 모두 돌아왔다. */
    RETURN;

    /**
     * 요청의 값은 이름 그대로만 받는다(명세: 목록에 없는 값이면 400).
     * Jackson 기본 동작은 숫자와 따옴표 숫자를 순서 번호로 읽고 앞뒤 공백도 잘라 준다.
     */
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static AwayEventType from(String name) {
        return valueOf(name);
    }
}

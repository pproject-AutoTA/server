package com.autota.server.domain.submission.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.time.Instant;

/**
 * 제출 때 브라우저가 보낸 과정 기록(PROC-04). 키 입력 원문이 아니라 요약한 수치다.
 * 학생 브라우저가 보고한 값이라 의심 라벨의 근거로만 쓰고 판정과 점수에는 쓰지 않는다.
 * 과정 기록이 없는 제출은 여덟 컬럼이 모두 null이다. 그래서 숫자도 nullable 타입으로 둔다.
 */
@Embeddable
public record SubmissionActivity(
        // 문제를 연 시각. 학생 기기의 시계 기준이다
        @Column(name = "activity_opened_at") Instant openedAt,
        // 입력이 있었던 시간 합(ms)
        @Column(name = "activity_active_ms") Long activeMs,
        // 타이핑으로 넣은 글자 수
        @Column(name = "activity_inserted_chars") Integer insertedChars,
        @Column(name = "activity_deleted_chars") Integer deletedChars,
        // 한 번의 입력으로 들어온 최대 글자 수
        @Column(name = "activity_max_insert_chars") Integer maxInsertChars,
        // 붙여넣기·끌어다 놓기 시도 횟수
        @Column(name = "activity_paste_attempts") Integer pasteAttempts,
        // 붙여넣기로 실제 들어간 글자 수
        @Column(name = "activity_pasted_chars") Integer pastedChars,
        // 브라우저가 보고한 code의 글자 수. 실제 길이와 다르면 NO_LOG다
        @Column(name = "activity_final_code_length") Integer finalCodeLength
) {
}

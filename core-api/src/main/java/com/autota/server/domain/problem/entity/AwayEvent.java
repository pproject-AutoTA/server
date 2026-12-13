package com.autota.server.domain.problem.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** 학생이 문제 화면을 벗어나거나 돌아온 기록 한 건(PROC-08). 제출에 묶지 않고 학생·문제 기준으로 쌓는다. */
@Entity
@Table(name = "away_events", indexes = @Index(columnList = "problem_id, student_id, id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AwayEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "problem_id", nullable = false)
    private Problem problem;

    /** users.id. 다른 도메인이라 연관관계 대신 id만 둔다. */
    @Column(nullable = false)
    private Long studentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private AwayEventType type;

    /** 서버가 요청을 받은 시각. 브라우저의 시각은 받지 않는다. */
    @Column(nullable = false, updatable = false)
    private Instant occurredAt;

    public static AwayEvent create(Problem problem, Long studentId, AwayEventType type, Instant occurredAt) {
        AwayEvent event = new AwayEvent();
        event.problem = problem;
        event.studentId = studentId;
        event.type = type;
        event.occurredAt = occurredAt;
        return event;
    }
}

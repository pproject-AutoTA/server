package com.autota.server.domain.assignment.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "assignments")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Assignment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** courses.id. 다른 도메인이라 연관관계 대신 id만 둔다. */
    @Column(nullable = false)
    private Long courseId;

    /** 1~100자. 길이 검증은 API(400)에서. */
    @Column(nullable = false)
    private String title;

    /** 마감. 이후 제출은 409(SUBMISSION-002). */
    @Column(nullable = false)
    private Instant dueAt;

    /** C1. 값이 있으면 마감 후 제출을 받고 감점한다. Must에서는 항상 null. */
    @Column(precision = 5, scale = 2)
    private BigDecimal latePenaltyRate;

    /** S3. 이 시각 이후 학생에게 점수를 공개한다. Must에서는 항상 null. */
    private Instant scoreReleaseAt;

    /**
     * PROC-01 응시 제한. 기본은 모두 꺼짐. 제출이 생긴 뒤에는 바꿀 수 없다(수정 API 없음).
     * DB 기본값이 없으면 과제가 이미 있는 테이블에 NOT NULL 컬럼을 추가하지 못한다(ddl-auto: update).
     */
    @ColumnDefault("false")
    @Column(nullable = false)
    private boolean fullscreenRequired;

    @ColumnDefault("false")
    @Column(nullable = false)
    private boolean pasteBlocked;

    @ColumnDefault("false")
    @Column(nullable = false)
    private boolean activityLogged;

    /** create()가 채운다. 이후 수정 불가. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public static Assignment create(Long courseId, String title, Instant dueAt) {
        return create(courseId, title, dueAt, false, false, false);
    }

    public static Assignment create(Long courseId, String title, Instant dueAt,
                                    boolean fullscreenRequired, boolean pasteBlocked, boolean activityLogged) {
        Assignment assignment = new Assignment();
        assignment.courseId = courseId;
        assignment.title = title;
        assignment.dueAt = dueAt;
        assignment.fullscreenRequired = fullscreenRequired;
        assignment.pasteBlocked = pasteBlocked;
        assignment.activityLogged = activityLogged;
        assignment.createdAt = Instant.now();
        return assignment;
    }
}

package com.autota.server.domain.run.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Duration;
import java.time.Instant;

/**
 * 제출 전 코드 실행 한 건(SUB-08). 성적·제출 이력과 무관해 제출(submissions)과 테이블을 나눈다.
 * 코드는 저장하지 않는다. 큐 메시지에만 싣고, 결과를 본 뒤에는 다시 쓸 일이 없다.
 */
@Entity
@Table(name = "runs", indexes = {
        @Index(columnList = "student_id, requested_at DESC"),
        // 하루 지난 기록을 지울 때 쓴다.
        @Index(columnList = "requested_at")})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Run {
    /** 큐 메시지의 runId. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 다른 도메인(problem)이라 id만 들고 있는다. */
    @Column(nullable = false)
    private Long problemId;

    /** 다른 도메인(user)이라 id만 들고 있는다. */
    @Column(nullable = false)
    private Long studentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private RunStatus status;

    /** 서버 수신 시각. 요청 간격 제한과 시작 대기 제한 시간의 기준이다. */
    @Column(nullable = false)
    private Instant requestedAt;

    /** RunStarted를 반영한 시각(서버 시계). 실행 제한 시간의 기준이다. 시작 전이면 null. */
    private Instant startedAt;

    /**
     * 시작한 뒤 결과를 기다려 주는 시간(초). 요청할 때의 케이스 수와 시간 제한으로 정한다.
     * 문제가 나중에 바뀌어도 이 실행의 기준은 그대로다.
     */
    @Column(nullable = false)
    private int runLimitSeconds;

    /** DONE이면 워커가 실행을 끝낸 시각(RunResult.finishedAt), FAILED면 실패를 반영한 시각. */
    private Instant finishedAt;

    private Run(Long problemId, Long studentId, Instant requestedAt, int runLimitSeconds) {
        this.problemId = problemId;
        this.studentId = studentId;
        this.status = RunStatus.PENDING;
        this.requestedAt = requestedAt;
        this.runLimitSeconds = runLimitSeconds;
    }

    public static Run create(Long problemId, Long studentId, Instant requestedAt, int runLimitSeconds) {
        return new Run(problemId, studentId, requestedAt, runLimitSeconds);
    }

    public boolean isFinished() {
        return status == RunStatus.DONE || status == RunStatus.FAILED;
    }

    /**
     * 기다려 줄 시간을 넘겼는가. 시작 전이면 요청한 때부터 startTimeout, 시작했으면 시작한 때부터 이 실행의 제한 시간이다.
     * 둘을 나누지 않으면 늦게 시작한 실행이 도는 중에 실패로 보였다가 결과가 온 뒤 DONE으로 바뀐다.
     */
    public boolean isOverdue(Instant now, Duration startTimeout) {
        return switch (status) {
            case PENDING -> requestedAt.plus(startTimeout).isBefore(now);
            case RUNNING -> startedAt.plusSeconds(runLimitSeconds).isBefore(now);
            case DONE, FAILED -> false;
        };
    }

    /** 워커가 컨테이너를 띄우기 직전에 알려 온다(RunStarted). */
    public void markRunning(Instant startedAt) {
        this.status = RunStatus.RUNNING;
        this.startedAt = startedAt;
    }

    public void markDone(Instant finishedAt) {
        this.status = RunStatus.DONE;
        this.finishedAt = finishedAt;
    }

    public void markFailed(Instant finishedAt) {
        this.status = RunStatus.FAILED;
        this.finishedAt = finishedAt;
    }
}

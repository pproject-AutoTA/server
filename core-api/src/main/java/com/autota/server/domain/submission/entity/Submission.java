package com.autota.server.domain.submission.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "submissions",
        indexes = @Index(columnList = "problem_id, student_id, submitted_at DESC"),
        check = @CheckConstraint(constraint = "octet_length(code) <= 65536"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Submission {
    /** 큐 메시지의 submission_id. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 다른 도메인(problem)이라 id만 들고 있는다. */
    @Column(nullable = false)
    private Long problemId;

    /** 다른 도메인(user)이라 id만 들고 있는다. */
    @Column(nullable = false)
    private Long studentId;

    /** 64KB 상한은 API 검증과 DB CHECK가 막는다(SUBMISSION-004). */
    @Column(nullable = false, columnDefinition = "text")
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private SubmissionStatus status;

    /** DONE일 때만 값이 있다. FLAG는 판정이 아니다(lint_results.flagged). */
    @Enumerated(EnumType.STRING)
    @Column(length = 8)
    private Verdict verdict;

    /** 케이스 중 최댓값. API의 executionTimeMs. */
    private Integer cpuTimeMs;

    /** 케이스 중 최댓값. */
    private Integer memoryKb;

    private Integer passedCount;

    /** 비공개 케이스 통과 수. API의 hiddenPassed. */
    private Integer hiddenPassedCount;

    /** pytest 채점의 변조 의심. 다른 채점이거나 DONE이 아니거나 워커가 확인하지 못했으면 null. 교수에게만 내린다. */
    private Boolean tamperSuspected;

    /** 서버 수신 시각. 마감 판정 기준이다. */
    @Column(nullable = false)
    private Instant submittedAt;

    /** DONE이면 워커가 채점을 끝낸 시각(JudgeResult.judgedAt), FAILED면 실패를 반영한 시각. */
    private Instant judgedAt;

    /** 과정 기록(PROC-04). 수집을 켠 과제에서 브라우저가 읽을 수 있는 값을 보냈을 때만 있다. */
    @Embedded
    private SubmissionActivity activity;

    private Submission(Long problemId, Long studentId, String code, Instant submittedAt) {
        this.problemId = problemId;
        this.studentId = studentId;
        this.code = code;
        this.status = SubmissionStatus.PENDING;
        this.submittedAt = submittedAt;
    }

    public static Submission create(Long problemId, Long studentId, String code) {
        return new Submission(problemId, studentId, code, Instant.now());
    }

    /** 과정 기록을 붙인다. 저장하기 전에 부른다. */
    public void attachActivity(SubmissionActivity activity) {
        this.activity = activity;
    }

    /** 워커가 채점 컨테이너를 띄우기 직전에 알려 온다(JudgeStarted). */
    public void markRunning() {
        this.status = SubmissionStatus.RUNNING;
    }

    /** 채점 결과 반영(JudgeResult DONE). 시간·메모리는 케이스 중 최댓값이고, 모든 케이스가 SKIPPED면 null이다. */
    public void markDone(Verdict verdict, Integer cpuTimeMs, Integer memoryKb, int passedCount,
                         int hiddenPassedCount, Boolean tamperSuspected, Instant judgedAt) {
        this.status = SubmissionStatus.DONE;
        this.verdict = verdict;
        this.cpuTimeMs = cpuTimeMs;
        this.memoryKb = memoryKb;
        this.passedCount = passedCount;
        this.hiddenPassedCount = hiddenPassedCount;
        this.tamperSuspected = tamperSuspected;
        this.judgedAt = judgedAt;
    }

    /** 채점 시스템 실패. 재제출 금지 문제라도 다시 낼 수 있게 된다. */
    public void markFailed() {
        this.status = SubmissionStatus.FAILED;
        this.judgedAt = Instant.now();
    }
}

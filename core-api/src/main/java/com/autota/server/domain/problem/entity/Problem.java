package com.autota.server.domain.problem.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;

import java.time.Instant;

@Entity
@Table(name = "problems")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Problem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** assignments.id. 다른 도메인이라 연관관계 대신 id만 둔다. */
    @Column(nullable = false)
    private Long assignmentId;

    /** 1~100자. 길이·범위 검증은 API(400)에서. */
    @Column(nullable = false)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String description;

    @Column(nullable = false, columnDefinition = "text")
    private String inputFormat;

    @Column(nullable = false, columnDefinition = "text")
    private String outputFormat;

    /** CPU 시간 기준(ADR 0004). API에서는 timeLimitMs. 100~10000. */
    @Column(nullable = false)
    private int cpuTimeLimitMs;

    /** 32~512. */
    @Column(nullable = false)
    private int memoryLimitMb;

    /** 기본값은 이 컬럼이 생기기 전에 등록한 문제에 들어간다. */
    @Enumerated(EnumType.STRING)
    @ColumnDefault("'STDIO'")
    @Column(nullable = false, length = 16)
    private JudgeMode judgeMode;

    /** PYTEST에서만 값이 있다. 학생에게 보인다. 파일마다 64KB 이하. */
    @Column(columnDefinition = "text")
    private String publicTestCode;

    /** PYTEST에서만 값이 있다. 학생에게는 어떤 API로도 내리지 않는다. */
    @Column(columnDefinition = "text")
    private String hiddenTestCode;

    /** API에서는 resubmitAllowed. false면 두 번째 제출은 409(SUBMISSION-003). */
    @Column(nullable = false)
    private boolean allowResubmit;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ProblemStatus status;

    /** 과제 안 표시 순서. */
    @Column(nullable = false)
    private int orderNo;

    /** create()가 채운다. 이후 수정 불가. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    private Problem(Long assignmentId, String title, String description, String inputFormat, String outputFormat,
                    int cpuTimeLimitMs, int memoryLimitMb, JudgeMode judgeMode, String publicTestCode,
                    String hiddenTestCode, boolean allowResubmit, int orderNo, Instant createdAt) {
        this.assignmentId = assignmentId;
        this.title = title;
        this.description = description;
        this.inputFormat = inputFormat;
        this.outputFormat = outputFormat;
        this.cpuTimeLimitMs = cpuTimeLimitMs;
        this.memoryLimitMb = memoryLimitMb;
        this.judgeMode = judgeMode;
        this.publicTestCode = publicTestCode;
        this.hiddenTestCode = hiddenTestCode;
        this.allowResubmit = allowResubmit;
        this.orderNo = orderNo;
        this.createdAt = createdAt;
        this.status = ProblemStatus.PUBLISHED; // Must에서는 등록 즉시 학생에게 보인다
    }

    public static Problem create(Long assignmentId, String title, String description, String inputFormat,
                                 String outputFormat, int cpuTimeLimitMs, int memoryLimitMb, JudgeMode judgeMode,
                                 String publicTestCode, String hiddenTestCode, boolean allowResubmit, int orderNo) {
        return new Problem(assignmentId, title, description, inputFormat, outputFormat,
                cpuTimeLimitMs, memoryLimitMb, judgeMode, publicTestCode, hiddenTestCode, allowResubmit, orderNo,
                Instant.now());
    }
}

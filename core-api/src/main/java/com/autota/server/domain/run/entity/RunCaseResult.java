package com.autota.server.domain.run.entity;

import com.autota.server.domain.submission.entity.Verdict;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

/** 코드 실행의 케이스별 결과. 공개 케이스만 실행하므로 여기 있는 행은 모두 학생에게 보인다. */
@Entity
@Table(name = "run_case_results",
        uniqueConstraints = @UniqueConstraint(columnNames = {"run_id", "case_no"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RunCaseResult {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 실행 기록을 지우면 함께 지워진다(DB의 ON DELETE CASCADE). */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "run_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Run run;

    /** 문제 안 케이스 번호(testcases.order_no). 입력과 기대 출력은 조회할 때 문제에서 읽는다. */
    @Column(nullable = false)
    private int caseNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private Verdict verdict;

    /** API의 timeMs. SKIPPED면 null. */
    private Integer cpuTimeMs;

    /** 학생의 실제 출력. 워커가 1KB에서 잘라 보낸다. */
    @Column(columnDefinition = "text")
    private String actualOutput;

    /** 표준 에러의 마지막 4KB. API의 errorMessage. 에러 출력이 없으면 null. */
    @Column(columnDefinition = "text")
    private String stderr;

    private RunCaseResult(Run run, int caseNo, Verdict verdict, Integer cpuTimeMs, String actualOutput,
                          String stderr) {
        this.run = run;
        this.caseNo = caseNo;
        this.verdict = verdict;
        this.cpuTimeMs = cpuTimeMs;
        this.actualOutput = actualOutput;
        this.stderr = stderr;
    }

    public static RunCaseResult create(Run run, int caseNo, Verdict verdict, Integer cpuTimeMs,
                                       String actualOutput, String stderr) {
        return new RunCaseResult(run, caseNo, verdict, cpuTimeMs, actualOutput,
                stderr == null || stderr.isEmpty() ? null : stderr);
    }
}

package com.autota.server.domain.submission.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** 제출의 점수. 채점이 끝난(DONE) 제출마다 한 행이고, 성적에는 학생의 마지막 제출의 점수가 쓰인다. */
@Entity
@Table(name = "scores")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Score {
    private static final BigDecimal FULL_SCORE = BigDecimal.valueOf(100);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 점수가 있는 제출은 지우지 못한다(RESTRICT). */
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "submission_id", nullable = false, unique = true)
    private Submission submission;

    /** 채점 결과로 계산한 점수. 소수 둘째 자리까지. */
    @Column(nullable = false, precision = 5, scale = 2)
    private BigDecimal autoScore;

    /** 교수가 조정한 점수. 조정한 적이 없으면 null이고, 그때 성적은 autoScore다. */
    @Column(precision = 5, scale = 2)
    private BigDecimal finalScore;

    private Score(Submission submission, BigDecimal autoScore) {
        this.submission = submission;
        this.autoScore = autoScore;
    }

    public static Score create(Submission submission, int passedCount, int totalCount) {
        // shortcut: 문제마다 그룹이 1개(100점, RATIO)라 통과 비율로 계산한다, 그룹 배점(S2)이 생기면 그룹별 합산으로 바꾼다
        return new Score(submission, FULL_SCORE.multiply(BigDecimal.valueOf(passedCount))
                .divide(BigDecimal.valueOf(totalCount), 2, RoundingMode.HALF_UP));
    }

    /** 성적으로 쓰는 점수. 조정했으면 조정 점수, 아니면 자동 점수다. */
    public BigDecimal grade() {
        return finalScore != null ? finalScore : autoScore;
    }

    /** 점수를 조정하고 남길 이력 한 행을 돌려준다. 조정 전 점수는 그때 성적으로 쓰이던 값이다. */
    public ScoreAdjustment adjust(BigDecimal score, String reason, Long professorId) {
        BigDecimal before = grade();
        this.finalScore = score.setScale(2, RoundingMode.HALF_UP);
        return ScoreAdjustment.create(this, before, finalScore, reason, professorId);
    }
}

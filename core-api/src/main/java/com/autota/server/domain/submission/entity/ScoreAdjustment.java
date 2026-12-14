package com.autota.server.domain.submission.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

/** 점수 조정 이력. 조정마다 한 행이 쌓이고 고치거나 지우지 않는다. */
@Entity
@Table(name = "score_adjustments")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ScoreAdjustment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "score_id", nullable = false)
    private Score score;

    /** 조정 직전에 성적으로 쓰이던 점수. 첫 조정이면 자동 점수다. */
    @Column(nullable = false, precision = 5, scale = 2)
    private BigDecimal beforeScore;

    @Column(nullable = false, precision = 5, scale = 2)
    private BigDecimal afterScore;

    @Column(nullable = false, columnDefinition = "text")
    private String reason;

    /** 조정한 교수(users.id). 다른 도메인이라 id만 들고 있는다. */
    @Column(nullable = false)
    private Long adjustedBy;

    @Column(nullable = false)
    private Instant adjustedAt;

    private ScoreAdjustment(Score score, BigDecimal beforeScore, BigDecimal afterScore, String reason,
                            Long adjustedBy, Instant adjustedAt) {
        this.score = score;
        this.beforeScore = beforeScore;
        this.afterScore = afterScore;
        this.reason = reason;
        this.adjustedBy = adjustedBy;
        this.adjustedAt = adjustedAt;
    }

    /** 점수를 바꾸는 Score.adjust에서만 만든다. */
    static ScoreAdjustment create(Score score, BigDecimal beforeScore, BigDecimal afterScore, String reason,
                                  Long adjustedBy) {
        return new ScoreAdjustment(score, beforeScore, afterScore, reason, adjustedBy, Instant.now());
    }
}

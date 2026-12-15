package com.autota.server.domain.problem.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 학생·문제당 한 행. 화면 이탈 기록을 저장할 때 잠그는 대상이고(겹쳐 들어온 기록을 한 줄로 세운다),
 * 기록 목록만으로는 알 수 없는 마지막 이탈 시각을 둔다.
 */
@Entity
@Table(name = "away_summaries",
        uniqueConstraints = @UniqueConstraint(columnNames = {"problem_id", "student_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AwaySummary {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "problem_id", nullable = false)
    private Problem problem;

    /** users.id. 다른 도메인이라 연관관계 대신 id만 둔다. */
    @Column(nullable = false)
    private Long studentId;

    /** 마지막 이탈 시각. 상한(100회)에 걸려 저장하지 않은 이탈도 반영한다. 이탈이 아직 없으면 null. */
    private Instant lastAwayAt;

    public static AwaySummary create(Problem problem, Long studentId) {
        AwaySummary summary = new AwaySummary();
        summary.problem = problem;
        summary.studentId = studentId;
        return summary;
    }

    public void markAway(Instant at) {
        this.lastAwayAt = at;
    }
}

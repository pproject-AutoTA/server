package com.autota.server.domain.problem.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "testcases",
        uniqueConstraints = @UniqueConstraint(columnNames = {"problem_id", "order_no"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Testcase {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 그룹을 거치지 않고 바로 조회하려고 문제도 직접 가리킨다. group의 문제와 같아야 한다(DB 복합 FK). */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "problem_id", nullable = false)
    private Problem problem;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "group_id", nullable = false,
            foreignKey = @ForeignKey(foreignKeyDefinition =
                    "FOREIGN KEY (group_id, problem_id) REFERENCES testcase_groups (id, problem_id)"))
    private TestcaseGroup group;

    @Column(nullable = false, columnDefinition = "text")
    private String input;

    @Column(nullable = false, columnDefinition = "text")
    private String expectedOutput;

    /** 비공개 케이스는 학생에게 통과 개수만 보여 준다. */
    @Column(name = "is_public", nullable = false)
    private boolean isPublic;

    /** 문제 안 순서. 응답의 testcases[].no. */
    @Column(nullable = false)
    private int orderNo;

    /** create()가 채운다. 이후 수정 불가. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    private Testcase(Problem problem, TestcaseGroup group, String input, String expectedOutput,
                     boolean isPublic, int orderNo, Instant createdAt) {
        this.problem = problem;
        this.group = group;
        this.input = input;
        this.expectedOutput = expectedOutput;
        this.isPublic = isPublic;
        this.orderNo = orderNo;
        this.createdAt = createdAt;
    }

    public static Testcase create(Problem problem, TestcaseGroup group, String input, String expectedOutput,
                                  boolean isPublic, int orderNo) {
        return new Testcase(problem, group, input, expectedOutput, isPublic, orderNo, Instant.now());
    }
}

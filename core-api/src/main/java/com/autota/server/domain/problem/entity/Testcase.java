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

    /** pytest 문제의 테스트 함수 이름. 이 값이 있으면 입력과 기대 출력은 없는 케이스다. */
    @Column(columnDefinition = "text")
    private String name;

    /** 비공개 케이스는 학생에게 통과 개수만 보여 준다. */
    @Column(name = "is_public", nullable = false)
    private boolean isPublic;

    /** 문제 안 순서. 응답의 testcases[].no. */
    @Column(nullable = false)
    private int orderNo;

    /** create()가 채운다. 이후 수정 불가. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    private Testcase(Problem problem, TestcaseGroup group, String input, String expectedOutput, String name,
                     boolean isPublic, int orderNo, Instant createdAt) {
        this.problem = problem;
        this.group = group;
        this.input = input;
        this.expectedOutput = expectedOutput;
        this.name = name;
        this.isPublic = isPublic;
        this.orderNo = orderNo;
        this.createdAt = createdAt;
    }

    public static Testcase create(Problem problem, TestcaseGroup group, String input, String expectedOutput,
                                  boolean isPublic, int orderNo) {
        return new Testcase(problem, group, input, expectedOutput, null, isPublic, orderNo, Instant.now());
    }

    /** pytest 문제의 케이스. 입력과 기대 출력 컬럼이 NOT NULL이라 빈 문자열로 저장하고, 읽을 때 null로 돌려준다. */
    public static Testcase createFunction(Problem problem, TestcaseGroup group, String name, boolean isPublic,
                                          int orderNo) {
        return new Testcase(problem, group, "", "", name, isPublic, orderNo, Instant.now());
    }

    public String getInput() {
        return name == null ? input : null;
    }

    public String getExpectedOutput() {
        return name == null ? expectedOutput : null;
    }
}

package com.autota.server.domain.assignment.dto;

import com.autota.server.domain.problem.entity.JudgeMode;
import com.autota.server.domain.submission.entity.SubmissionStatus;
import com.autota.server.domain.submission.entity.Verdict;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 과제·문제 목록의 과제 1건. 역할에 따라 값이 없는 필드는 빼지 않고 null로 내린다. */
public record AssignmentResponse(
        @Schema(example = "1")
        Long id,
        @Schema(example = "1주차 과제")
        String title,
        @Schema(description = "마감 시각. 한국 시간", example = "2026-12-20T23:59:00")
        LocalDateTime dueAt,
        @Schema(description = "전체화면 필수", example = "false")
        boolean fullscreenRequired,
        @Schema(description = "붙여넣기 차단", example = "false")
        boolean pasteBlocked,
        @Schema(description = "과정 기록 수집", example = "false")
        boolean activityLogged,
        @Schema(description = "점수 공개 시각. 한국 시간. 공개를 정한 적이 없으면 null", example = "2026-12-21T09:00:00")
        LocalDateTime scoreReleaseAt,
        @Schema(description = "지금 학생에게 점수가 공개돼 있는지", example = "false")
        boolean scoreReleased,
        /** 교수만 값, 학생은 null */
        @Schema(description = "수업 참여 학생 수. 학생에게는 null", example = "32")
        Integer studentCount,
        /** 과제 안 표시 순서대로. 문제가 없으면 빈 배열 */
        @Schema(description = "표시 순서대로. 문제가 없으면 빈 배열")
        List<Problem> problems
) {
    /** TODO(submission): submittedStudentCount·mySubmission은 submission 도메인이 생길 때까지 항상 null이다. */
    @Schema(name = "AssignmentProblem", description = "과제에 속한 문제")
    public record Problem(
            @Schema(example = "1")
            Long id,
            @Schema(example = "두 수의 합")
            String title,
            @Schema(description = "채점 방식. STDIO, PYTEST", example = "STDIO")
            JudgeMode judgeMode,
            @Schema(description = "재제출 허용 여부", example = "true")
            boolean resubmitAllowed,
            /** 공개+비공개 합계 */
            @Schema(description = "테스트케이스 수. 공개와 비공개 합계. PYTEST면 테스트 함수 수", example = "5")
            int testcaseCount,
            /** 교수만 값, 학생은 null */
            @Schema(description = "제출한 학생 수. 학생에게는 null. 제출 기능 전까지 항상 null")
            Integer submittedStudentCount,
            /** 학생만 값. 제출이 없거나 교수면 null */
            @Schema(description = "내 최근 제출. 교수이거나 제출이 없으면 null. 제출 기능 전까지 항상 null")
            MySubmission mySubmission
    ) {
    }

    /** 내 성적 대상 제출(마지막 제출). */
    /** TODO(submission): status·verdict는 submission 도메인에 enum이 생기면 String 대신 그 타입으로 바꾼다. */
    @Schema(name = "MySubmission", description = "내 최근 제출")
    public record MySubmission(
            @Schema(example = "10")
            Long submissionId,
            @Schema(description = "PENDING, RUNNING, DONE, FAILED", example = "DONE")
            SubmissionStatus status,
            /** PENDING, RUNNING, DONE, FAILED */
            /** 채점 전에는 null */
            @Schema(description = "판정. 채점 전에는 null", example = "AC")
            Verdict verdict,
            /** 채점 전에는 null */
            @Schema(description = "통과한 케이스 수. 채점 전에는 null", example = "5")
            Integer passedCount,
            @Schema(description = "전체 케이스 수", example = "5")
            int totalCount,
            @Schema(example = "2026-12-10T14:30:00")
            LocalDateTime submittedAt,
            /** 조정했으면 조정 점수, 아니면 자동 점수 */
            @Schema(description = "점수(100점 만점). 공개 전이거나 채점이 끝나지 않았으면 null", example = "80.5")
            BigDecimal score
    ) {
    }
}

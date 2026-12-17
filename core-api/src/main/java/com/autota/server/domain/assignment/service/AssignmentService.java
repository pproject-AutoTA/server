package com.autota.server.domain.assignment.service;

import com.autota.server.domain.assignment.dto.AssignmentResponse;
import com.autota.server.domain.assignment.entity.Assignment;
import com.autota.server.domain.assignment.repository.AssignmentRepository;
import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.course.service.CourseService;
import com.autota.server.domain.problem.dto.ProblemSummary;
import com.autota.server.domain.problem.service.ProblemQueryService;
import com.autota.server.domain.submission.dto.LatestSubmission;
import com.autota.server.domain.submission.service.SubmissionQueryService;
import com.autota.server.domain.user.entity.Role;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AssignmentService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final AssignmentRepository assignmentRepository;
    private final CourseService courseService;
    private final ProblemQueryService problemQueryService;
    private final SubmissionQueryService submissionQueryService;

    /** 학생은 참여한 수업, 교수는 개설한 수업의 과제를 마감순으로 본다. */
    @Transactional(readOnly = true)
    public List<AssignmentResponse> getAssignments(Long courseId, AuthUser user) {
        courseService.checkAccess(courseId, user);

        // 수강생 수는 교수에게만 내린다(학생은 null). 한 수업의 과제는 값이 모두 같다.
        Integer studentCount = user.is(Role.PROFESSOR) ? courseService.countStudents(courseId) : null;

        List<Assignment> assignments = assignmentRepository.findByCourseIdOrderByDueAtAsc(courseId);

        // 과제마다 조회하면 N+1이 되므로 과제 id 목록으로 한 번에 가져와 과제별로 묶는다. 제출 정보도 문제 id 목록으로 한 번에.
        List<ProblemSummary> problems = problemQueryService
                .getSummaries(assignments.stream().map(Assignment::getId).toList());
        List<Long> problemIds = problems.stream().map(ProblemSummary::id).toList();
        // 제출한 학생 수는 교수에게만, 내 제출은 학생에게만 내린다(반대쪽은 null).
        Map<Long, Integer> submittedCounts = user.is(Role.PROFESSOR)
                ? submissionQueryService.countSubmittedStudents(problemIds) : null;
        Map<Long, LatestSubmission> mySubmissions = user.is(Role.PROFESSOR)
                ? Map.of() : submissionQueryService.getLatestSubmissions(user.id(), problemIds);

        Instant now = Instant.now();
        Set<Long> released = assignments.stream().filter(a -> a.isScoreReleased(now))
                .map(Assignment::getId).collect(Collectors.toSet());
        Map<Long, List<AssignmentResponse.Problem>> problemsByAssignment = problems.stream()
                .collect(Collectors.groupingBy(ProblemSummary::assignmentId, Collectors.mapping(
                        problem -> toProblem(problem,
                                submittedCounts == null ? null : submittedCounts.getOrDefault(problem.id(), 0),
                                mySubmissions.get(problem.id()), released.contains(problem.assignmentId())),
                        Collectors.toList())));

        return assignments.stream()
                .map(assignment -> new AssignmentResponse(
                        assignment.getId(),
                        assignment.getTitle(),
                        LocalDateTime.ofInstant(assignment.getDueAt(), SEOUL),
                        assignment.isFullscreenRequired(),
                        assignment.isPasteBlocked(),
                        assignment.isActivityLogged(),
                        assignment.getScoreReleaseAt() == null ? null
                                : LocalDateTime.ofInstant(assignment.getScoreReleaseAt(), SEOUL),
                        released.contains(assignment.getId()),
                        studentCount,
                        problemsByAssignment.getOrDefault(assignment.getId(), List.of())
                ))
                .toList();
    }

    private static AssignmentResponse.Problem toProblem(ProblemSummary problem, Integer submittedStudentCount,
                                                        LatestSubmission mine, boolean scoreReleased) {
        return new AssignmentResponse.Problem(
                problem.id(),
                problem.title(),
                problem.judgeMode(),
                problem.resubmitAllowed(),
                (int) problem.testcaseCount(),
                submittedStudentCount,
                mine == null ? null : new AssignmentResponse.MySubmission(
                        mine.id(),
                        mine.status(),
                        mine.verdict(),
                        mine.passedCount(),
                        (int) problem.testcaseCount(),
                        LocalDateTime.ofInstant(mine.submittedAt(), SEOUL),
                        scoreReleased ? mine.score() : null)
        );
    }
}

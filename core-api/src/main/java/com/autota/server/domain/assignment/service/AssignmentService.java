package com.autota.server.domain.assignment.service;

import com.autota.server.domain.assignment.dto.AssignmentResponse;
import com.autota.server.domain.assignment.entity.Assignment;
import com.autota.server.domain.assignment.repository.AssignmentRepository;
import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.course.service.CourseService;
import com.autota.server.domain.problem.dto.ProblemSummary;
import com.autota.server.domain.problem.service.ProblemQueryService;
import com.autota.server.domain.user.entity.Role;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AssignmentService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final AssignmentRepository assignmentRepository;
    private final CourseService courseService;
    private final ProblemQueryService problemQueryService;

    /** 학생은 참여한 수업, 교수는 개설한 수업의 과제를 마감순으로 본다. */
    @Transactional(readOnly = true)
    public List<AssignmentResponse> getAssignments(Long courseId, AuthUser user) {
        courseService.checkAccess(courseId, user);

        // 수강생 수는 교수에게만 내린다(학생은 null). 한 수업의 과제는 값이 모두 같다.
        Integer studentCount = user.is(Role.PROFESSOR) ? courseService.countStudents(courseId) : null;

        List<Assignment> assignments = assignmentRepository.findByCourseIdOrderByDueAtAsc(courseId);

        // 과제마다 조회하면 N+1이 되므로 과제 id 목록으로 한 번에 가져와 과제별로 묶는다.
        Map<Long, List<AssignmentResponse.Problem>> problemsByAssignment = problemQueryService
                .getSummaries(assignments.stream().map(Assignment::getId).toList()).stream()
                .collect(Collectors.groupingBy(ProblemSummary::assignmentId,
                        Collectors.mapping(AssignmentService::toProblem, Collectors.toList())));

        return assignments.stream()
                .map(assignment -> new AssignmentResponse(
                        assignment.getId(),
                        assignment.getTitle(),
                        LocalDateTime.ofInstant(assignment.getDueAt(), SEOUL),
                        studentCount,
                        problemsByAssignment.getOrDefault(assignment.getId(), List.of())
                ))
                .toList();
    }

    private static AssignmentResponse.Problem toProblem(ProblemSummary problem) {
        // TODO(submission): submission 도메인이 생기면 아래 두 필드를 채운다. 지금은 항상 null이다.
        //  - submittedStudentCount: 한 번 이상 제출한 학생 수. 교수만 값, 학생은 null.
        //  - mySubmission: 내 최신 제출 1건. 학생만 값, 제출이 없거나 교수면 null.
        //  - 문제마다 조회하지 않고 문제 id 목록으로 한 번에 가져온다.
        return new AssignmentResponse.Problem(
                problem.id(),
                problem.title(),
                problem.resubmitAllowed(),
                (int) problem.testcaseCount(),
                null,
                null
        );
    }
}

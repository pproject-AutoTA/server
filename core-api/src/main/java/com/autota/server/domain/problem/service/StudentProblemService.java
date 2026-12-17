package com.autota.server.domain.problem.service;

import com.autota.server.domain.assignment.dto.AssignmentInfo;
import com.autota.server.domain.assignment.service.AssignmentQueryService;
import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.course.service.CourseService;
import com.autota.server.domain.problem.dto.StudentProblemResponse;
import com.autota.server.domain.problem.entity.Problem;
import com.autota.server.domain.problem.repository.ProblemRepository;
import com.autota.server.domain.problem.repository.TestcaseRepository;
import com.autota.server.global.exception.BusinessException;
import com.autota.server.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class StudentProblemService {
    private final ProblemRepository problemRepository;
    private final TestcaseRepository testcaseRepository;
    private final AssignmentQueryService assignmentQueryService;
    private final CourseService courseService;

    /** 공개 케이스만 내리고, 비공개는 totalTestcaseCount에만 포함한다(응답 testcases에는 isPublic=true인 케이스만). */
    @Transactional(readOnly = true)
    public StudentProblemResponse getProblem(Long problemId, AuthUser student) {
        Problem problem = problemRepository.findById(problemId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROBLEM_NOT_FOUND));

        AssignmentInfo assignment = assignmentQueryService.getInfo(problem.getAssignmentId());
        courseService.checkAccess(assignment.courseId(), student); // 참여하지 않은 수업이면 COURSE-004

        List<StudentProblemResponse.Testcase> testcases = testcaseRepository.findPublicByProblem(problem).stream()
                .map(t -> new StudentProblemResponse.Testcase(t.getOrderNo(), t.getName(), t.getInput(),
                        t.getExpectedOutput()))
                .toList();

        return new StudentProblemResponse(
                problem.getId(),
                problem.getAssignmentId(),
                assignment.courseId(),
                problem.getTitle(),
                problem.getDescription(),
                problem.getInputFormat(),
                problem.getOutputFormat(),
                problem.getJudgeMode(),
                problem.getPublicTestCode(),
                problem.getCpuTimeLimitMs(),
                problem.getMemoryLimitMb(),
                problem.isAllowResubmit(),
                assignment.dueAt(),
                assignment.fullscreenRequired(),
                assignment.pasteBlocked(),
                assignment.activityLogged(),
                testcases,
                (int) testcaseRepository.countByProblem(problem)
        );
    }
}

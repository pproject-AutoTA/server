package com.autota.server.domain.problem.service;

import com.autota.server.domain.assignment.dto.AssignmentInfo;
import com.autota.server.domain.assignment.service.AssignmentQueryService;
import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.course.service.CourseService;
import com.autota.server.domain.problem.dto.ProblemCreateRequest;
import com.autota.server.domain.problem.dto.ProblemCreateResponse;
import com.autota.server.domain.problem.dto.ProfessorProblemResponse;
import com.autota.server.domain.problem.entity.Problem;
import com.autota.server.domain.problem.entity.ScoringMode;
import com.autota.server.domain.problem.entity.Testcase;
import com.autota.server.domain.problem.entity.TestcaseGroup;
import com.autota.server.domain.problem.repository.ProblemRepository;
import com.autota.server.domain.problem.repository.TestcaseGroupRepository;
import com.autota.server.domain.problem.repository.TestcaseRepository;
import com.autota.server.global.exception.BusinessException;
import com.autota.server.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ProfessorProblemService {
    private final ProblemRepository problemRepository;
    private final TestcaseGroupRepository testcaseGroupRepository;
    private final TestcaseRepository testcaseRepository;
    private final AssignmentQueryService assignmentQueryService;
    private final CourseService courseService;

    /** 문제와 테스트케이스를 한 번에 등록한다. 그룹은 서버가 1개(100점, RATIO)를 만들어 모든 케이스를 넣는다. */
    @Transactional
    public ProblemCreateResponse createProblem(Long assignmentId, ProblemCreateRequest request, AuthUser professor) {
        AssignmentInfo assignment = assignmentQueryService.getInfo(assignmentId); // 없으면 ASSIGNMENT-001
        courseService.checkAccess(assignment.courseId(), professor);              // 남의 수업이면 COURSE-004

        // shortcut: 동시에 등록하면 순서가 겹칠 수 있다, 표시 순서를 바꾸는 기능(C7)이 생기면 다시 본다
        int orderNo = (int) problemRepository.countByAssignmentId(assignmentId) + 1;

        Problem problem = problemRepository.save(Problem.create(
                assignmentId,
                request.title(),
                request.description(),
                request.inputFormat(),
                request.outputFormat(),
                request.timeLimitMs(),
                request.memoryLimitMb(),
                request.resubmitAllowed(),
                orderNo
        ));

        TestcaseGroup group = testcaseGroupRepository.save(
                TestcaseGroup.create(problem, null, new BigDecimal("100"), ScoringMode.RATIO, 1)
        );

        List<Testcase> testcases = new ArrayList<>();
        for (int i = 0; i < request.testcases().size(); i++) {
            ProblemCreateRequest.Testcase t = request.testcases().get(i);
            testcases.add(Testcase.create(problem, group, t.input(), t.expectedOutput(), t.isPublic(), i + 1));
        }
        testcaseRepository.saveAll(testcases);

        return new ProblemCreateResponse(problem.getId(), problem.getAssignmentId(), problem.getTitle(), testcases.size());
    }

    /** 비공개 케이스까지 전부 내린다(응답 testcases에 isPublic=false인 케이스도 포함). */
    @Transactional(readOnly = true)
    public ProfessorProblemResponse getProblem(Long problemId, AuthUser professor) {
        Problem problem = problemRepository.findById(problemId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROBLEM_NOT_FOUND));

        AssignmentInfo assignment = assignmentQueryService.getInfo(problem.getAssignmentId());
        courseService.checkAccess(assignment.courseId(), professor); // 남의 수업이면 COURSE-004

        List<ProfessorProblemResponse.Testcase> testcases = testcaseRepository.findByProblemOrderByOrderNoAsc(problem).stream()
                .map(t -> new ProfessorProblemResponse.Testcase(t.getOrderNo(), t.getInput(), t.getExpectedOutput(), t.isPublic()))
                .toList();

        return new ProfessorProblemResponse(
                problem.getId(),
                problem.getAssignmentId(),
                assignment.courseId(),
                problem.getTitle(),
                problem.getDescription(),
                problem.getInputFormat(),
                problem.getOutputFormat(),
                problem.getCpuTimeLimitMs(),
                problem.getMemoryLimitMb(),
                problem.isAllowResubmit(),
                assignment.dueAt(),
                assignment.fullscreenRequired(),
                assignment.pasteBlocked(),
                assignment.activityLogged(),
                testcases
        );
    }
}

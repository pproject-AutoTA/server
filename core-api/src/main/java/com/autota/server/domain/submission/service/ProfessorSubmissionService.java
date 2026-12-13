package com.autota.server.domain.submission.service;

import com.autota.server.domain.assignment.service.AssignmentQueryService;
import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.course.service.CourseService;
import com.autota.server.domain.problem.dto.ProblemJudgeInfo;
import com.autota.server.domain.problem.service.ProblemQueryService;
import com.autota.server.domain.submission.dto.MySubmissionDetailResponse;
import com.autota.server.domain.submission.dto.ProfessorSubmissionDetailResponse;
import com.autota.server.domain.submission.dto.ProfessorSubmissionsResponse;
import com.autota.server.domain.submission.dto.StudentLatestSubmission;
import com.autota.server.domain.submission.entity.Score;
import com.autota.server.domain.submission.entity.Submission;
import com.autota.server.domain.submission.entity.SubmissionCaseResult;
import com.autota.server.domain.submission.repository.ScoreRepository;
import com.autota.server.domain.submission.repository.SubmissionCaseResultRepository;
import com.autota.server.domain.submission.repository.SubmissionRepository;
import com.autota.server.domain.user.dto.UserSummary;
import com.autota.server.domain.user.service.UserService;
import com.autota.server.global.exception.BusinessException;
import com.autota.server.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 교수의 제출 검토(RES-03). 소유 검사는 수업 기준이라 남의 수업이면 COURSE-004다. */
@Service
@RequiredArgsConstructor
public class ProfessorSubmissionService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final SubmissionRepository submissionRepository;
    private final SubmissionCaseResultRepository caseResultRepository;
    private final ScoreRepository scoreRepository;
    private final ProblemQueryService problemQueryService;
    private final AssignmentQueryService assignmentQueryService;
    private final CourseService courseService;
    private final UserService userService;

    /** 문제 하나의 제출 검토 목록. 수강생마다 한 행이고 학번순이다. 제출하지 않은 학생도 나온다. */
    @Transactional(readOnly = true)
    public List<ProfessorSubmissionsResponse> getSubmissions(AuthUser professor, long problemId) {
        ProblemJudgeInfo problem = problemQueryService.getJudgeInfo(problemId);
        Long courseId = assignmentQueryService.getInfo(problem.assignmentId()).courseId();
        courseService.checkAccess(courseId, professor);

        int totalCount = problem.testcases().size();
        Map<Long, StudentLatestSubmission> latest = submissionRepository.findLatestByProblemId(problemId).stream()
                .collect(Collectors.toMap(StudentLatestSubmission::studentId, Function.identity()));

        return userService.findSummaries(courseService.getStudentIds(courseId)).stream()
                .map(student -> new ProfessorSubmissionsResponse(student.id(), student.name(), student.studentNo(),
                        toLatest(latest.get(student.id()), totalCount)))
                .toList();
    }

    /** 제출 상세. 학생용과 달리 마감 전에도 비공개 케이스까지 내린다. */
    @Transactional(readOnly = true)
    public ProfessorSubmissionDetailResponse getSubmission(AuthUser professor, long submissionId) {
        Submission s = submissionRepository.findById(submissionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SUBMISSION_NOT_FOUND));
        ProblemJudgeInfo problem = problemQueryService.getJudgeInfo(s.getProblemId());
        courseService.checkAccess(assignmentQueryService.getInfo(problem.assignmentId()).courseId(), professor);

        // 채점 전·FAILED는 케이스 결과가 없어 빈 배열이 된다.
        Map<Long, SubmissionCaseResult> results = caseResultRepository.findBySubmission(s).stream()
                .collect(Collectors.toMap(SubmissionCaseResult::getTestcaseId, Function.identity()));
        List<MySubmissionDetailResponse.Testcase> testcases = problem.testcases().stream()
                .filter(t -> results.containsKey(t.id()))
                .map(t -> {
                    SubmissionCaseResult r = results.get(t.id());
                    return new MySubmissionDetailResponse.Testcase(t.no(), t.isPublic(), r.getVerdict(),
                            r.getCpuTimeMs(), t.input(), t.expectedOutput(), r.getActualOutput());
                })
                .toList();
        Optional<UserSummary> student = userService.findSummaries(List.of(s.getStudentId())).stream().findFirst();

        return new ProfessorSubmissionDetailResponse(
                s.getId(),
                s.getProblemId(),
                s.getStudentId(),
                student.map(UserSummary::name).orElse(null),
                student.map(UserSummary::studentNo).orElse(null),
                s.getStatus(),
                s.getVerdict(),
                s.getCode(),
                LocalDateTime.ofInstant(s.getSubmittedAt(), SEOUL),
                s.getJudgedAt() == null ? null : LocalDateTime.ofInstant(s.getJudgedAt(), SEOUL),
                s.getCpuTimeMs(),
                s.getMemoryKb(),
                testcases,
                scoreRepository.findBySubmission(s).map(Score::getAutoScore).orElse(null));
    }

    private static ProfessorSubmissionsResponse.Latest toLatest(StudentLatestSubmission s, int totalCount) {
        if (s == null) {
            return null;
        }
        // 과정 기록 수집(PROC-04)과 pytest 채점(SUB-05) 전이라 의심 라벨과 변조 의심은 자리만 둔다.
        return new ProfessorSubmissionsResponse.Latest(s.id(), s.status(), s.verdict(), s.passedCount(), totalCount,
                LocalDateTime.ofInstant(s.submittedAt(), SEOUL), s.autoScore(), List.of(), null);
    }
}

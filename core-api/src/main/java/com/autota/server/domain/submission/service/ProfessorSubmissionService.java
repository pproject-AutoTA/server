package com.autota.server.domain.submission.service;

import com.autota.server.domain.assignment.dto.AssignmentInfo;
import com.autota.server.domain.assignment.service.AssignmentQueryService;
import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.course.service.CourseService;
import com.autota.server.domain.problem.dto.ProblemJudgeInfo;
import com.autota.server.domain.problem.service.ProblemQueryService;
import com.autota.server.domain.submission.dto.MySubmissionDetailResponse;
import com.autota.server.domain.submission.dto.ProfessorSubmissionDetailResponse;
import com.autota.server.domain.submission.dto.ProfessorSubmissionsResponse;
import com.autota.server.domain.submission.dto.ScoreAdjustRequest;
import com.autota.server.domain.submission.dto.ScoreAdjustResponse;
import com.autota.server.domain.submission.dto.StudentLatestSubmission;
import com.autota.server.domain.submission.dto.SubmissionActivityResponse;
import com.autota.server.domain.submission.dto.SuspicionLabel;
import com.autota.server.domain.submission.entity.Score;
import com.autota.server.domain.submission.entity.Submission;
import com.autota.server.domain.submission.entity.SubmissionActivity;
import com.autota.server.domain.submission.entity.SubmissionCaseResult;
import com.autota.server.domain.submission.repository.ScoreAdjustmentRepository;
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
    private final ScoreAdjustmentRepository adjustmentRepository;
    private final ProblemQueryService problemQueryService;
    private final AssignmentQueryService assignmentQueryService;
    private final CourseService courseService;
    private final UserService userService;
    private final SuspicionLabeler suspicionLabeler;

    /** 문제 하나의 제출 검토 목록. 수강생마다 한 행이고 학번순이다. 제출하지 않은 학생도 나온다. */
    @Transactional(readOnly = true)
    public List<ProfessorSubmissionsResponse> getSubmissions(AuthUser professor, long problemId) {
        ProblemJudgeInfo problem = problemQueryService.getJudgeInfo(problemId);
        AssignmentInfo assignment = assignmentQueryService.getInfo(problem.assignmentId());
        courseService.checkAccess(assignment.courseId(), professor);

        int totalCount = problem.testcases().size();
        Map<Long, StudentLatestSubmission> latest = submissionRepository.findLatestByProblemId(problemId).stream()
                .collect(Collectors.toMap(StudentLatestSubmission::studentId, Function.identity()));
        // 라벨은 코드와 과정 기록으로 계산한다. 수집을 켠 과제에서만 마지막 제출들을 코드까지 다시 읽는다.
        // shortcut: 학생 수만큼 코드(최대 64KB)를 읽는다, 목록이 느려지면 제출 때 코드 글자 수를 저장해 코드 없이 계산한다
        Map<Long, List<SuspicionLabel>> labels = !assignment.activityLogged() ? Map.of()
                : submissionRepository.findAllById(latest.values().stream().map(StudentLatestSubmission::id).toList())
                        .stream()
                        .collect(Collectors.toMap(Submission::getId,
                                s -> suspicionLabeler.label(s.getCode(), s.getActivity())));

        return userService.findSummaries(courseService.getStudentIds(assignment.courseId())).stream()
                .map(student -> new ProfessorSubmissionsResponse(student.id(), student.name(), student.studentNo(),
                        toLatest(latest.get(student.id()), totalCount, labels)))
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
        Optional<Score> score = scoreRepository.findBySubmission(s);
        List<ProfessorSubmissionDetailResponse.Adjustment> adjustments = score
                .map(adjustmentRepository::findByScoreOrderByIdDesc).orElse(List.of()).stream()
                .map(a -> new ProfessorSubmissionDetailResponse.Adjustment(a.getBeforeScore(), a.getAfterScore(),
                        a.getReason(), LocalDateTime.ofInstant(a.getAdjustedAt(), SEOUL)))
                .toList();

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
                score.map(Score::getAutoScore).orElse(null),
                score.map(Score::getFinalScore).orElse(null),
                adjustments);
    }

    /** 제출 과정 지표(PROC-06). 과정 기록 수집을 켜지 않은 과제면 기록과 라벨 없이 돌려준다. */
    @Transactional(readOnly = true)
    public SubmissionActivityResponse getActivity(AuthUser professor, long submissionId) {
        Submission s = submissionRepository.findById(submissionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SUBMISSION_NOT_FOUND));
        AssignmentInfo assignment = assignmentQueryService.getInfo(
                problemQueryService.getJudgeInfo(s.getProblemId()).assignmentId());
        courseService.checkAccess(assignment.courseId(), professor);

        boolean logged = assignment.activityLogged();
        SubmissionActivity a = logged ? s.getActivity() : null;
        return new SubmissionActivityResponse(
                s.getId(),
                s.getProblemId(),
                s.getStudentId(),
                logged,
                a == null ? null : new SubmissionActivityResponse.Activity(
                        LocalDateTime.ofInstant(a.openedAt(), SEOUL), a.activeMs(), a.insertedChars(),
                        a.deletedChars(), a.maxInsertChars(), a.pasteAttempts(), a.pastedChars(),
                        a.finalCodeLength()),
                logged ? suspicionLabeler.label(s.getCode(), a) : List.of(),
                null);                      // pytest 채점(SUB-05) 전이라 변조 의심은 자리만 둔다
    }

    /** 점수 조정. 마감이 지났고 채점이 끝난(DONE) 제출만 받는다. 조정마다 이력이 한 행 쌓인다. */
    @Transactional
    public ScoreAdjustResponse adjustScore(AuthUser professor, long submissionId, ScoreAdjustRequest request) {
        // 같은 제출의 조정이 겹치면 이력의 조정 전 점수가 어긋나므로 제출 행을 잠근다.
        Submission s = submissionRepository.findForUpdateById(submissionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SUBMISSION_NOT_FOUND));
        AssignmentInfo assignment = assignmentQueryService.getInfo(
                problemQueryService.getJudgeInfo(s.getProblemId()).assignmentId());
        courseService.checkAccess(assignment.courseId(), professor);
        // 점수는 채점이 끝난(DONE) 제출에만 있다. 마감 전에는 재제출로 성적 대상 제출이 바뀔 수 있어 받지 않는다.
        Score score = scoreRepository.findBySubmission(s).orElse(null);
        if (score == null || !LocalDateTime.now(SEOUL).isAfter(assignment.dueAt())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }

        adjustmentRepository.save(score.adjust(request.score(), request.reason(), professor.id()));
        return new ScoreAdjustResponse(s.getId(), score.getAutoScore(), score.getFinalScore());
    }

    private static ProfessorSubmissionsResponse.Latest toLatest(StudentLatestSubmission s, int totalCount,
                                                              Map<Long, List<SuspicionLabel>> labels) {
        if (s == null) {
            return null;
        }
        // pytest 채점(SUB-05) 전이라 변조 의심은 자리만 둔다.
        return new ProfessorSubmissionsResponse.Latest(s.id(), s.status(), s.verdict(), s.passedCount(), totalCount,
                LocalDateTime.ofInstant(s.submittedAt(), SEOUL), s.autoScore(), s.finalScore(),
                labels.getOrDefault(s.id(), List.of()), null);
    }
}

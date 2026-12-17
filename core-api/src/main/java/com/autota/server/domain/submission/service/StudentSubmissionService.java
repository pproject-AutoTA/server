package com.autota.server.domain.submission.service;

import com.autota.server.domain.assignment.dto.AssignmentInfo;
import com.autota.server.domain.assignment.service.AssignmentQueryService;
import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.course.service.CourseService;
import com.autota.server.domain.problem.dto.ProblemJudgeInfo;
import com.autota.server.domain.problem.service.ProblemQueryService;
import com.autota.server.domain.submission.dto.MySubmissionDetailResponse;
import com.autota.server.domain.submission.dto.MySubmissionsResponse;
import com.autota.server.domain.submission.dto.SubmissionSummary;
import com.autota.server.domain.submission.dto.SubmitResponse;
import com.autota.server.domain.submission.entity.Score;
import com.autota.server.domain.submission.entity.Submission;
import com.autota.server.domain.submission.entity.SubmissionActivity;
import com.autota.server.domain.submission.entity.SubmissionCaseResult;
import com.autota.server.domain.submission.entity.SubmissionStatus;
import com.autota.server.domain.submission.messaging.JudgePublisher;
import com.autota.server.domain.submission.messaging.JudgeRequest;
import com.autota.server.domain.submission.repository.ScoreRepository;
import com.autota.server.domain.submission.repository.SubmissionCaseResultRepository;
import com.autota.server.domain.submission.repository.SubmissionRepository;
import com.autota.server.global.exception.BusinessException;
import com.autota.server.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class StudentSubmissionService {
    private static final int MAX_CODE_BYTES = 65536;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** 낸 지 이보다 오래됐는데 끝나지 않았으면(PENDING·RUNNING) 채점 요청이나 결과를 잃은 것으로 본다. */
    private static final Duration STALE_AFTER = Duration.ofMinutes(30);

    private final SubmissionRepository submissionRepository;
    private final SubmissionCaseResultRepository caseResultRepository;
    private final ScoreRepository scoreRepository;
    private final ProblemQueryService problemQueryService;
    private final AssignmentQueryService assignmentQueryService;
    private final CourseService courseService;
    private final JudgePublisher judgePublisher;

    /** 문제 하나에 대한 내 제출 목록, 최신순. */
    @Transactional(readOnly = true)
    public List<MySubmissionsResponse> getMySubmissions(AuthUser user, long problemId) {
        ProblemJudgeInfo problem = problemQueryService.getJudgeInfo(problemId);
        AssignmentInfo assignment = assignmentQueryService.getInfo(problem.assignmentId());
        courseService.checkAccess(assignment.courseId(), user);

        List<SubmissionSummary> summary = submissionRepository.findSummaries(user.id(), problemId);
        int totalCount = problem.testcases().size();

        // 최신순이라 첫 번째가 마지막 제출(isLatest)
        Long latestId = summary.isEmpty() ? null : summary.get(0).id();

        return summary.stream()
                .map(s -> new MySubmissionsResponse(
                        s.id(),
                        s.status(),
                        s.verdict(),
                        s.passedCount(),
                        totalCount,
                        LocalDateTime.ofInstant(s.submittedAt(), SEOUL),
                        s.id().equals(latestId),
                        assignment.scoreReleased() ? s.score() : null))
                .toList();
    }

    /**
     * 내 제출 상세. 클라이언트가 채점이 끝날 때까지 2초마다 조회한다.
     * 마감 전에는 공개 케이스만 내리고 비공개는 개수만, 마감 후에는 비공개 케이스도 내리고 개수는 null.
     */
    @Transactional(readOnly = true)
    public MySubmissionDetailResponse getMySubmission(AuthUser user, long submissionId) {
        Submission s = submissionRepository.findById(submissionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SUBMISSION_NOT_FOUND));
        if (!s.getStudentId().equals(user.id())) {
            throw new BusinessException(ErrorCode.SUBMISSION_FORBIDDEN);
        }

        ProblemJudgeInfo problem = problemQueryService.getJudgeInfo(s.getProblemId());
        AssignmentInfo assignment = assignmentQueryService.getInfo(problem.assignmentId());
        boolean closed = LocalDateTime.now(SEOUL).isAfter(assignment.dueAt());

        // 채점 전·FAILED는 케이스 결과가 없어 빈 배열이 된다.
        List<MySubmissionDetailResponse.Testcase> testcases = List.of();
        if (s.getStatus() == SubmissionStatus.DONE) {
            Map<Long, SubmissionCaseResult> results = caseResultRepository.findBySubmission(s).stream()
                    .collect(Collectors.toMap(SubmissionCaseResult::getTestcaseId, Function.identity()));
            testcases = problem.testcases().stream()
                    .filter(t -> (closed || t.isPublic()) && results.containsKey(t.id()))
                    .map(t -> {
                        SubmissionCaseResult r = results.get(t.id());
                        return new MySubmissionDetailResponse.Testcase(t.no(), t.isPublic(), r.getVerdict(),
                                r.getCpuTimeMs(), t.name(), t.input(), t.expectedOutput(), r.getActualOutput());
                    })
                    .toList();
        }

        return new MySubmissionDetailResponse(
                s.getId(),
                s.getProblemId(),
                problem.judgeMode(),
                s.getStatus(),
                s.getVerdict(),
                s.getCode(),
                LocalDateTime.ofInstant(s.getSubmittedAt(), SEOUL),
                s.getJudgedAt() == null ? null : LocalDateTime.ofInstant(s.getJudgedAt(), SEOUL),
                s.getCpuTimeMs(),
                s.getMemoryKb(),
                testcases,
                closed ? null : s.getHiddenPassedCount(),
                closed ? null : (int) problem.testcases().stream().filter(t -> !t.isPublic()).count(),
                false,                      // Must에서는 항상 false (S1에서 lint_results.flagged)
                // 공개 전에는 점수를 읽지 않는다. 채점 전·FAILED는 점수 행이 없다.
                assignment.scoreReleased() ? scoreRepository.findBySubmission(s).map(Score::grade).orElse(null) : null,
                assignment.scoreReleased());
    }

    /**
     * 코드 제출. 저장하고 채점 요청을 큐에 넣은 뒤 바로 돌아온다(채점 결과는 result.queue로 온다).
     * activity는 요청에서 읽어 낸 과정 기록이고, 없거나 읽지 못했으면 null이다. 채점 요청에는 싣지 않는다.
     *
     * @Transactional을 붙이지 않는다. save()가 끝나면 바로 커밋되어야, 워커가 메시지를 받았을 때
     * 제출 행이 DB에 있다.
     */
    public SubmitResponse submit(AuthUser user, long problemId, String code, SubmissionActivity activity) {
        if (code.getBytes(StandardCharsets.UTF_8).length > MAX_CODE_BYTES) {
            throw new BusinessException(ErrorCode.CODE_TOO_LARGE);
        }

        ProblemJudgeInfo problem = problemQueryService.getJudgeInfo(problemId);
        AssignmentInfo assignment = assignmentQueryService.getInfo(problem.assignmentId());
        courseService.checkAccess(assignment.courseId(), user);

        // 마감 판정과 저장되는 submittedAt이 같은 시각이어야 해서 먼저 만든다. dueAt과 같은 시각까지는 받는다.
        Submission submission = Submission.create(problemId, user.id(), code);
        if (LocalDateTime.ofInstant(submission.getSubmittedAt(), SEOUL).isAfter(assignment.dueAt())) {
            throw new BusinessException(ErrorCode.DEADLINE_PASSED);
        }

        // 발행 실패를 FAILED로 돌리지 못한 채(DB 장애, 프로세스 종료) PENDING에 남은 제출과,
        // 채점은 시작됐는데 결과가 반영되지 못해 RUNNING에 남은 제출을 여기서 푼다.
        // shortcut: 큐가 30분 넘게 밀리면 채점 중인 제출도 FAILED가 된다, 그만큼 밀리기 시작하면 재발행 배치로 바꾼다
        Instant submittedAt = submission.getSubmittedAt();
        submissionRepository.failStaleUnfinished(problemId, user.id(), submittedAt.minus(STALE_AFTER), submittedAt);

        // 직전 제출이 FAILED(채점 시스템 실패)면 재제출 금지 문제라도 받는다.
        // shortcut: 동시에 두 번 누르면 둘 다 통과할 수 있다, 실제로 생기면 DB 제약이나 잠금으로 막는다
        if (!problem.allowResubmit()) {
            submissionRepository.findFirstByProblemIdAndStudentIdOrderBySubmittedAtDescIdDesc(problemId, user.id())
                    .filter(last -> last.getStatus() != SubmissionStatus.FAILED)
                    .ifPresent(last -> {
                        throw new BusinessException(ErrorCode.RESUBMIT_NOT_ALLOWED);
                    });
        }

        // 수집을 켜지 않은 과제에 온 과정 기록은 버린다. 켠 과제인데 기록이 없으면 조회 때 NO_LOG가 붙는다.
        if (assignment.activityLogged()) {
            submission.attachActivity(activity);
        }
        submissionRepository.save(submission);

        try {
            judgePublisher.publish(new JudgeRequest(submission.getId(), problemId, JudgeRequest.LANGUAGE, code,
                    problem.cpuTimeLimitMs(), problem.memoryLimitMb(),
                    problem.testcases().stream()
                            .map(t -> new JudgeRequest.Testcase(t.no(), t.input(), t.expectedOutput(), t.name(),
                                    t.isPublic())).toList(),
                    Instant.now(), problem.judgeMode(), problem.publicTestCode(), problem.hiddenTestCode()));
        } catch (RuntimeException e) {
            // PENDING으로 두면 재제출 금지 문제에서 학생이 막힌다. 이 저장마저 실패하면 다음 제출 때 failStaleUnfinished가 푼다.
            submission.markFailed();
            submissionRepository.save(submission);
            throw e;
        }

        return new SubmitResponse(
                submission.getId(),
                submission.getProblemId(),
                submission.getStatus(),
                LocalDateTime.ofInstant(submission.getSubmittedAt(), SEOUL));
    }
}

package com.autota.server.domain.submission.service;

import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.submission.dto.MySubmissionDetailResponse;
import com.autota.server.domain.submission.dto.MySubmissionsResponse;
import org.springframework.transaction.annotation.Transactional;
import com.autota.server.domain.submission.dto.SubmitResponse;
import com.autota.server.domain.submission.entity.Submission;
import com.autota.server.domain.submission.repository.SubmissionRepository;
import com.autota.server.global.exception.BusinessException;
import com.autota.server.global.exception.ErrorCode;
import java.nio.charset.StandardCharsets;
import com.autota.server.domain.submission.repository.SubmissionSummary;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

@Service
@RequiredArgsConstructor
public class StudentSubmissionService {
    private static final int MAX_CODE_BYTES = 65536;

    private final SubmissionRepository submissionRepository;
    //private final ProblemService problemService; (problem entity에다가 totalCount 열 추가하고 조회 메서드 생성)

    public List<MySubmissionsResponse> getMySubmissions(AuthUser user, long problemId) {
        //submission 중 problemId와 studentId가 모두 일치하는 submission의
            //Submission: id, status, verdict, passedCount, submittedAt
                //totalCount (problem에서 계산)
            //Problem: totalCount
        List<SubmissionSummary> summary = submissionRepository.findSummaries(user.id(), problemId);
        //int totalCount = problemService.getTotalCount(problemId);
        int totalCount = 0; // TODO(problem): problem이 develop에 들어오면 윗줄로 교체

        // 최신순이라 첫 번째가 마지막 제출(isLatest)
        Long latestId = summary.isEmpty() ? null : summary.get(0).id();

        return summary.stream()
                .map(s -> new MySubmissionsResponse(
                        s.id(),
                        s.status().name(),
                        s.verdict() == null ? null : s.verdict().name(), // 채점 전이면 null
                        s.passedCount(),
                        totalCount,
                        LocalDateTime.ofInstant(s.submittedAt(), ZoneId.of("Asia/Seoul")),
                        s.id().equals(latestId)))
                .toList();
    }

    /**
     * 내 제출 상세. 클라이언트가 채점이 끝날 때까지 2초마다 조회한다.
     *
     * TODO(problem·assignment): 두 도메인이 develop에 들어오면 testcases·hiddenTotal을 채운다.
     * 지금은 testcases가 항상 빈 배열이고 hiddenTotal은 0이다.
     *
     * 필요한 것(이름은 예시):
     *   problem 도메인: 그 문제의 케이스 전부(id, no, isPublic, input, expectedOutput)와 마감 시각(dueAt)
     *   submission 도메인: SubmissionCaseResultRepository.findBySubmission(submission)
     *
     * 채우는 규칙:
     *   - status가 DONE일 때만 testcases를 채운다. 채점 전·FAILED는 빈 배열
     *   - 케이스 결과를 testcaseId로 문제의 케이스와 맞춰 no 순으로 내린다
     *     (no, isPublic, verdict, timeMs = cpuTimeMs, input, expectedOutput, actualOutput)
     *   - 마감 전(now <= dueAt): 공개 케이스만 넣고, hiddenPassed = hiddenPassedCount,
     *     hiddenTotal = 비공개 케이스 수
     *   - 마감 후: 비공개 케이스도 넣고, hiddenPassed·hiddenTotal은 둘 다 null
     */
    @Transactional(readOnly = true)
    public MySubmissionDetailResponse getMySubmission(AuthUser user, long submissionId) {
        Submission s = submissionRepository.findById(submissionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SUBMISSION_NOT_FOUND));
        if (!s.getStudentId().equals(user.id())) {
            throw new BusinessException(ErrorCode.SUBMISSION_FORBIDDEN);
        }

        return new MySubmissionDetailResponse(
                s.getId(),
                s.getProblemId(),
                s.getStatus().name(),
                s.getVerdict() == null ? null : s.getVerdict().name(),
                s.getCode(),
                LocalDateTime.ofInstant(s.getSubmittedAt(), ZoneId.of("Asia/Seoul")),
                s.getJudgedAt() == null ? null : LocalDateTime.ofInstant(s.getJudgedAt(), ZoneId.of("Asia/Seoul")),
                s.getCpuTimeMs(),
                s.getMemoryKb(),
                List.of(),                  // TODO(problem·assignment)
                s.getHiddenPassedCount(),   // TODO(assignment): 마감 후에는 null
                0,                          // TODO(problem): 비공개 케이스 수, 마감 후에는 null
                false);                     // Must에서는 항상 false (S1에서 lint_results.flagged)
    }

    /**
     * 코드 제출. 저장하고 채점 요청을 큐에 넣은 뒤 바로 돌아온다(채점 결과는 result.queue로 온다).
     *
     * @Transactional을 붙이지 않는다. save()가 끝나면 바로 커밋되어야, 워커가 메시지를 받았을 때
     * 제출 행이 DB에 있다.
     *
     * TODO(problem·assignment·course): 세 도메인이 develop에 들어오면 아래 "나중에" 부분을 채운다.
     * 지금은 문제·수강·마감·재제출 확인이 없고 채점 요청도 보내지 않아서, 제출이 PENDING에 머문다.
     *
     * problem 도메인에 필요한 것(이름은 예시):
     *   ProblemJudgeInfo problemService.getJudgeInfo(problemId)  // 없으면 PROBLEM_NOT_FOUND
     *   record ProblemJudgeInfo(Long courseId, Instant dueAt, boolean allowResubmit,
     *                           int cpuTimeLimitMs, int memoryLimitMb, List<JudgeCase> testcases)
     *   testcases는 공개+비공개 전부, order_no 순(no, input, expectedOutput)
     */
    public SubmitResponse submit(AuthUser user, long problemId, String code) {
        if (code.getBytes(StandardCharsets.UTF_8).length > MAX_CODE_BYTES) {
            throw new BusinessException(ErrorCode.CODE_TOO_LARGE);
        }

        // 나중에 1) 문제 확인 (PROBLEM-001)
        //   ProblemJudgeInfo problem = problemService.getJudgeInfo(problemId);
        // 나중에 2) 수강 확인 (COURSE-004)
        //   courseService.checkAccess(problem.courseId(), user);
        // 나중에 3) 마감 확인 (SUBMISSION-002). dueAt과 같은 시각까지는 받는다.
        //   마감 판정과 저장되는 submittedAt이 같은 시각이어야 하므로, 이때 Submission 생성자가
        //   now를 받도록 바꾼다.
        //   Instant now = Instant.now();
        //   if (now.isAfter(problem.dueAt())) throw new BusinessException(ErrorCode.DEADLINE_PASSED);
        // 나중에 4) 재제출 확인 (SUBMISSION-003). 직전 제출이 FAILED면 재제출 금지 문제라도 받는다.
        //   SubmissionRepository에 추가:
        //     Optional<Submission> findFirstByProblemIdAndStudentIdOrderBySubmittedAtDescIdDesc(Long problemId, Long studentId);
        //   if (!problem.allowResubmit()) {
        //       submissionRepository.findFirstByProblemIdAndStudentIdOrderBySubmittedAtDescIdDesc(problemId, user.id())
        //               .filter(last -> last.getStatus() != SubmissionStatus.FAILED)
        //               .ifPresent(last -> { throw new BusinessException(ErrorCode.RESUBMIT_NOT_ALLOWED); });
        //   }

        Submission submission = submissionRepository.save(Submission.create(problemId, user.id(), code));

        // 나중에 5) 채점 요청 발행. JudgePublisher를 필드로 주입한다.
        //   shortcut: 발행이 실패하면 제출이 PENDING에 남는다, 실제로 생기면 outbox나 재발행 배치로 바꾼다
        //   judgePublisher.publish(new JudgeRequest(submission.getId(), problemId, JudgeRequest.LANGUAGE, code,
        //           problem.cpuTimeLimitMs(), problem.memoryLimitMb(),
        //           problem.testcases().stream()
        //                   .map(t -> new JudgeRequest.Testcase(t.no(), t.input(), t.expectedOutput())).toList(),
        //           Instant.now()));

        return new SubmitResponse(
                submission.getId(),
                submission.getProblemId(),
                submission.getStatus().name(),
                LocalDateTime.ofInstant(submission.getSubmittedAt(), ZoneId.of("Asia/Seoul")));
    }
}

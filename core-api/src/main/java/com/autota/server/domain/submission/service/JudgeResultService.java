package com.autota.server.domain.submission.service;

import com.autota.server.domain.problem.dto.ProblemJudgeInfo;
import com.autota.server.domain.problem.service.ProblemQueryService;
import com.autota.server.domain.submission.entity.JudgeFailure;
import com.autota.server.domain.submission.entity.Score;
import com.autota.server.domain.submission.entity.Submission;
import com.autota.server.domain.submission.entity.SubmissionCaseResult;
import com.autota.server.domain.submission.entity.SubmissionStatus;
import com.autota.server.domain.submission.entity.Verdict;
import com.autota.server.domain.submission.messaging.JudgeResult;
import com.autota.server.domain.submission.repository.JudgeFailureRepository;
import com.autota.server.domain.submission.repository.ScoreRepository;
import com.autota.server.domain.submission.repository.SubmissionCaseResultRepository;
import com.autota.server.domain.submission.repository.SubmissionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 큐로 받은 채점 결과를 제출에 반영한다. 큐는 at-least-once라 같은 메시지가 여러 번 올 수 있다.
 * 언제 반영하고 언제 무시하는지는 contracts/README.md "멱등 규칙" 표를 따른다. 없는 제출의 메시지는 버린다.
 */
@Service
@RequiredArgsConstructor
public class JudgeResultService {
    private final SubmissionRepository submissionRepository;
    private final SubmissionCaseResultRepository caseResultRepository;
    private final JudgeFailureRepository judgeFailureRepository;
    private final ScoreRepository scoreRepository;
    private final ProblemQueryService problemQueryService;

    /** 채점 시작. PENDING일 때만 RUNNING으로 바꾼다. 결과보다 늦게 오면 무시된다. */
    @Transactional
    public void started(long submissionId) {
        submissionRepository.findForUpdateById(submissionId)
                .filter(s -> s.getStatus() == SubmissionStatus.PENDING)
                .ifPresent(Submission::markRunning);
    }

    @Transactional
    public void apply(JudgeResult result) {
        if (result.status() == JudgeResult.Status.DONE) {
            done(result);
        } else {
            // 워커가 마지막 시도까지 실패하고 보낸다. 재시도 횟수는 첫 시도를 뺀 값이다.
            failed(result.submissionId(), result.attempt() - 1,
                    result.error().code() + ": " + result.error().message());
        }
    }

    /** 채점 자체의 실패. PENDING·RUNNING일 때만 FAILED로 바꾸고 실패 이력을 남긴다. */
    @Transactional
    public void failed(long submissionId, int retryCount, String reason) {
        submissionRepository.findForUpdateById(submissionId)
                .filter(s -> s.getStatus() == SubmissionStatus.PENDING || s.getStatus() == SubmissionStatus.RUNNING)
                .ifPresent(s -> {
                    s.markFailed();
                    judgeFailureRepository.save(JudgeFailure.create(s, retryCount, reason));
                });
    }

    /**
     * DONE이 아닐 때만 반영한다. FAILED 뒤에 와도 실제 결과가 있으니 덮어쓴다. DONE은 바뀌지 않는다.
     * 자동 점수도 여기서 만든다. 점수 기준은 문제의 전체 케이스 수다.
     */
    private void done(JudgeResult result) {
        Submission s = submissionRepository.findForUpdateById(result.submissionId()).orElse(null);
        if (s == null || s.getStatus() == SubmissionStatus.DONE) {
            return;
        }
        // 메시지의 케이스는 문제 안 번호(no)로 온다. 저장은 testcase id로 한다.
        Map<Integer, ProblemJudgeInfo.Testcase> testcases = problemQueryService.getJudgeInfo(s.getProblemId())
                .testcases().stream().collect(Collectors.toMap(ProblemJudgeInfo.Testcase::no, Function.identity()));
        List<JudgeResult.Case> cases = result.cases();
        int passedCount = (int) cases.stream().filter(c -> c.verdict() == Verdict.AC).count();

        judgeFailureRepository.deleteBySubmission(s);
        s.markDone(result.verdict(),
                max(cases, JudgeResult.Case::cpuTimeMs),
                max(cases, JudgeResult.Case::memoryKb),
                passedCount,
                (int) cases.stream()
                        .filter(c -> c.verdict() == Verdict.AC && !testcases.get(c.no()).isPublic()).count(),
                result.tamperSuspected(),
                result.judgedAt());
        scoreRepository.save(Score.create(s, passedCount, testcases.size()));
        caseResultRepository.saveAll(cases.stream()
                .map(c -> SubmissionCaseResult.create(s, testcases.get(c.no()).id(), c.verdict(),
                        c.cpuTimeMs(), c.memoryKb(), c.actualOutput()))
                .toList());
    }

    /** 측정값이 있는 케이스 중 최댓값. 모두 SKIPPED면 null. */
    private static Integer max(List<JudgeResult.Case> cases, Function<JudgeResult.Case, Integer> value) {
        return cases.stream().map(value).filter(Objects::nonNull).max(Integer::compare).orElse(null);
    }
}

package com.autota.server.domain.run.service;

import com.autota.server.domain.assignment.service.AssignmentQueryService;
import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.course.service.CourseService;
import com.autota.server.domain.problem.dto.ProblemJudgeInfo;
import com.autota.server.domain.problem.entity.JudgeMode;
import com.autota.server.domain.problem.service.ProblemQueryService;
import com.autota.server.domain.run.dto.RunDetailResponse;
import com.autota.server.domain.run.dto.RunResponse;
import com.autota.server.domain.run.entity.Run;
import com.autota.server.domain.run.entity.RunCaseResult;
import com.autota.server.domain.run.entity.RunStatus;
import com.autota.server.domain.run.messaging.RunPublisher;
import com.autota.server.domain.run.messaging.RunRequest;
import com.autota.server.domain.run.repository.RunCaseResultRepository;
import com.autota.server.domain.run.repository.RunRepository;
import com.autota.server.global.exception.BusinessException;
import com.autota.server.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 제출 전 코드 실행(SUB-08). 공개 테스트케이스만 돌리고 성적·제출 이력·과정 기록에는 남기지 않는다. */
@Service
@RequiredArgsConstructor
public class StudentRunService {
    private static final int MAX_CODE_BYTES = 65536;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** 한 학생이 실행을 다시 요청할 수 있는 간격. 문제가 달라도 같이 센다. */
    static final Duration MIN_INTERVAL = Duration.ofSeconds(5);
    /**
     * 요청한 지 이보다 오래됐는데 시작하지 못했으면 요청을 잃었거나 워커가 버린 것으로 본다.
     * 워커가 요청을 버리는 시간(judge.run.max-age, run.queue의 x-message-ttl) 60초에 시작 알림이 오는 여유 5초를 더했다.
     */
    static final Duration START_TIMEOUT = Duration.ofSeconds(65);
    /**
     * 시작한 실행의 결과를 기다려 주는 시간에서 케이스 실행 몫을 뺀 부분.
     * 워커의 여유(judge.run-margin 30초)와 Job이 뜨는 시간(judge.kubernetes.start-timeout 60초)에 결과가 오는 여유 10초를 더했다.
     */
    static final Duration RUN_OVERHEAD = Duration.ofSeconds(100);
    /** 케이스 하나의 벽시계 상한. 채점 이미지와 같은 식이다: 제한 × 3 + 2초(judge-image/run.py). */
    private static final int WALL_FACTOR = 3;
    private static final Duration WALL_EXTRA = Duration.ofSeconds(2);
    /** 실행 기록을 두는 기간. */
    static final Duration RETENTION = Duration.ofDays(1);

    private final RunRepository runRepository;
    private final RunCaseResultRepository caseResultRepository;
    private final ProblemQueryService problemQueryService;
    private final AssignmentQueryService assignmentQueryService;
    private final CourseService courseService;
    private final RunPublisher runPublisher;

    /**
     * 코드 실행 요청. 저장하고 실행 요청을 큐에 넣은 뒤 바로 돌아온다(결과는 run.result.queue로 온다).
     * 마감이 지났어도, 재제출 금지 문제여도 받는다. 성적과 무관하기 때문이다.
     *
     * @Transactional을 붙이지 않는다. save()가 끝나면 바로 커밋되어야, 워커가 보낸 결과를 받았을 때
     * 실행 행이 DB에 있다.
     */
    public RunResponse run(AuthUser user, long problemId, String code) {
        if (code.getBytes(StandardCharsets.UTF_8).length > MAX_CODE_BYTES) {
            throw new BusinessException(ErrorCode.CODE_TOO_LARGE);
        }

        ProblemJudgeInfo problem = problemQueryService.getJudgeInfo(problemId);
        courseService.checkAccess(assignmentQueryService.getInfo(problem.assignmentId()).courseId(), user);
        if (problem.judgeMode() == JudgeMode.PYTEST) {
            throw new BusinessException(ErrorCode.RUN_NOT_SUPPORTED);
        }

        // shortcut: 동시에 두 번 누르면 둘 다 통과할 수 있다, 실제로 부담이 되면 학생별 잠금으로 막는다
        Instant now = Instant.now();
        runRepository.findFirstByStudentIdOrderByRequestedAtDescIdDesc(user.id())
                .filter(last -> last.getRequestedAt().isAfter(now.minus(MIN_INTERVAL)))
                .ifPresent(last -> {
                    throw new BusinessException(ErrorCode.RUN_TOO_FREQUENT);
                });

        // shortcut: 따로 도는 정리 작업 없이 요청이 올 때 지운다, 요청이 끊기면 마지막 기록이 하루 넘게 남는다
        runRepository.deleteRequestedBefore(now.minus(RETENTION));

        List<RunRequest.Testcase> publicCases = problem.testcases().stream()
                .filter(ProblemJudgeInfo.Testcase::isPublic)
                .map(t -> new RunRequest.Testcase(t.no(), t.input(), t.expectedOutput()))
                .toList();

        Run run = Run.create(problemId, user.id(), now, runLimitSeconds(problem.cpuTimeLimitMs(), publicCases.size()));
        if (publicCases.isEmpty()) {
            // 돌릴 케이스가 없다. 워커에 보내지 않고 빈 결과로 끝낸다.
            run.markDone(now);
            return toResponse(runRepository.save(run));
        }
        runRepository.save(run);

        try {
            runPublisher.publish(new RunRequest(run.getId(), problemId, RunRequest.LANGUAGE, code,
                    problem.cpuTimeLimitMs(), problem.memoryLimitMb(), publicCases, now));
        } catch (RuntimeException e) {
            // PENDING으로 두면 클라이언트가 제한 시간까지 헛되이 조회한다.
            run.markFailed(Instant.now());
            runRepository.save(run);
            throw e;
        }
        return toResponse(run);
    }

    /**
     * 내 실행 결과. 클라이언트가 실행이 끝날 때까지 2초마다 조회한다.
     * 제한 시간이 지나도록 시작하지 못했거나 끝나지 않은 실행은 여기서 FAILED로 돌린다.
     */
    public RunDetailResponse getMyRun(AuthUser user, long runId) {
        Run run = runRepository.findById(runId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RUN_NOT_FOUND));
        if (!run.getStudentId().equals(user.id())) {
            throw new BusinessException(ErrorCode.RUN_FORBIDDEN);
        }

        Instant now = Instant.now();
        if (run.isOverdue(now, START_TIMEOUT)) {
            runRepository.failIfStatus(runId, run.getStatus(), now);
            // 그 사이에 시작했거나 결과가 반영됐을 수 있어 다시 읽는다.
            run = runRepository.findById(runId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.RUN_NOT_FOUND));
        }

        // 끝나기 전·FAILED는 케이스 결과가 없어 빈 배열이 된다.
        List<RunDetailResponse.Testcase> testcases = List.of();
        if (run.getStatus() == RunStatus.DONE) {
            Map<Integer, ProblemJudgeInfo.Testcase> publicCases = problemQueryService.getJudgeInfo(run.getProblemId())
                    .testcases().stream()
                    .filter(ProblemJudgeInfo.Testcase::isPublic)
                    .collect(Collectors.toMap(ProblemJudgeInfo.Testcase::no, Function.identity()));
            // shortcut: 케이스를 번호로만 잇는다, 실행한 뒤 교수가 케이스를 지우거나 순서를 바꾸면 옛 결과가 새 입력과 함께 보인다(ERD)
            testcases = caseResultRepository.findByRunOrderByCaseNoAsc(run).stream()
                    // 실행한 뒤 비공개로 바뀌었거나 없어진 케이스는 내리지 않는다.
                    .filter(r -> publicCases.containsKey(r.getCaseNo()))
                    .map(r -> toTestcase(r, publicCases.get(r.getCaseNo())))
                    .toList();
        }

        return new RunDetailResponse(
                run.getId(),
                run.getProblemId(),
                run.getStatus(),
                LocalDateTime.ofInstant(run.getRequestedAt(), SEOUL),
                run.getFinishedAt() == null ? null : LocalDateTime.ofInstant(run.getFinishedAt(), SEOUL),
                testcases);
    }

    private static RunDetailResponse.Testcase toTestcase(RunCaseResult result, ProblemJudgeInfo.Testcase testcase) {
        return new RunDetailResponse.Testcase(result.getCaseNo(), result.getVerdict(), result.getCpuTimeMs(),
                testcase.input(), testcase.expectedOutput(), result.getActualOutput(), result.getStderr());
    }

    /** 모든 케이스가 벽시계 상한까지 가는 최악의 경우에 여유를 더한 시간. 워커가 컨테이너에 거는 상한보다 길어야 한다. */
    static int runLimitSeconds(int cpuTimeLimitMs, int caseCount) {
        Duration perCase = Duration.ofMillis((long) cpuTimeLimitMs * WALL_FACTOR).plus(WALL_EXTRA);
        return Math.toIntExact(perCase.multipliedBy(caseCount).plus(RUN_OVERHEAD).toSeconds());
    }

    private static RunResponse toResponse(Run run) {
        return new RunResponse(run.getId(), run.getProblemId(), run.getStatus(),
                LocalDateTime.ofInstant(run.getRequestedAt(), SEOUL));
    }
}

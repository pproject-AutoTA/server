package com.autota.server.domain.run.service;

import com.autota.server.domain.run.entity.Run;
import com.autota.server.domain.run.entity.RunCaseResult;
import com.autota.server.domain.run.entity.RunStatus;
import com.autota.server.domain.run.messaging.RunResult;
import com.autota.server.domain.run.repository.RunCaseResultRepository;
import com.autota.server.domain.run.repository.RunRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * 큐로 받은 실행 결과를 반영한다. 큐는 at-least-once라 같은 메시지가 여러 번 올 수 있다.
 * 규칙은 제출 채점과 같다(contracts/README.md "멱등 규칙"). 없는 실행(하루가 지나 지워진 것 포함)의 메시지는 버린다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RunResultService {
    private final RunRepository runRepository;
    private final RunCaseResultRepository caseResultRepository;

    /** 실행 시작. PENDING일 때만 RUNNING으로 바꾼다. 결과보다 늦게 오면 무시된다. */
    @Transactional
    public void started(long runId) {
        runRepository.findForUpdateById(runId)
                .filter(r -> r.getStatus() == RunStatus.PENDING)
                .ifPresent(r -> r.markRunning(Instant.now()));
    }

    @Transactional
    public void apply(RunResult result) {
        Run run = runRepository.findForUpdateById(result.runId()).orElse(null);
        if (run == null) {
            return;
        }
        if (result.status() == RunResult.Status.DONE) {
            // DONE이 아닐 때만 반영한다. 제한 시간이 지나 FAILED가 된 뒤에 와도 실제 결과가 있으니 덮어쓴다.
            if (run.getStatus() == RunStatus.DONE) {
                return;
            }
            run.markDone(result.finishedAt());
            caseResultRepository.saveAll(result.cases().stream()
                    .map(c -> RunCaseResult.create(run, c.no(), c.verdict(), c.cpuTimeMs(), c.actualOutput(),
                            c.stderr()))
                    .toList());
        } else if (!run.isFinished()) {
            // 실행 자체의 실패. 원인은 학생에게 보여 주지 않으므로 저장하지 않고 로그로만 남긴다.
            log.warn("실행 {} 실패: {}: {}", run.getId(), result.error().code(), result.error().message());
            run.markFailed(Instant.now());
        }
    }
}

package com.autota.server.domain.admin.service;

import com.autota.server.domain.admin.dto.JudgeFailuresResponse;
import com.autota.server.domain.admin.dto.StatusResponse;
import com.autota.server.domain.submission.dto.JudgeFailureInfo;
import com.autota.server.domain.submission.service.SubmissionQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
public class AdminService {
    private static final String JUDGE_QUEUE = "judge.queue";
    private static final String LINT_QUEUE = "lint.queue";
    private static final String RESULT_QUEUE = "result.queue";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final AmqpAdmin amqpAdmin;
    private final SubmissionQueryService submissionQueryService;

    public JudgeFailuresResponse getJudgeFailures(int page, int size) {
        Page<JudgeFailureInfo> failures = submissionQueryService.getJudgeFailures(page, size);
        List<JudgeFailuresResponse.Item> items = failures.getContent().stream()
                .map(f -> new JudgeFailuresResponse.Item(f.submissionId(), f.problemId(),
                        LocalDateTime.ofInstant(f.failedAt(), SEOUL), f.reason(), f.retryCount()))
                .toList();
        return new JudgeFailuresResponse(items, page, size, failures.getTotalElements());
    }

    public StatusResponse getStatus() {
        // 없는 큐는 null이 온다. lint.queue는 S1 전까지 없을 수 있다.
        QueueInformation judge = amqpAdmin.getQueueInfo(JUDGE_QUEUE);
        QueueInformation lint = amqpAdmin.getQueueInfo(LINT_QUEUE);
        QueueInformation result = amqpAdmin.getQueueInfo(RESULT_QUEUE);

        List<StatusResponse.Queue> queues = Stream.of(
                        toQueue(JUDGE_QUEUE, judge), toQueue(LINT_QUEUE, lint), toQueue(RESULT_QUEUE, result))
                .toList();
        StatusResponse.Workers workers = new StatusResponse.Workers(consumers(judge), consumers(lint));

        // "오늘"은 한국 시간 자정부터다.
        int todayJudged = submissionQueryService.countJudgedSince(LocalDate.now(SEOUL).atStartOfDay(SEOUL).toInstant());
        Integer avgJudgeTimeMs = submissionQueryService.averageJudgeTimeMsSince(Instant.now().minus(1, ChronoUnit.HOURS));
        return new StatusResponse(queues, workers, todayJudged, avgJudgeTimeMs);
    }

    private StatusResponse.Queue toQueue(String name, QueueInformation info) {
        return new StatusResponse.Queue(name, info == null ? 0 : (int) info.getMessageCount(), null);
    }

    private int consumers(QueueInformation info) {
        return info == null ? 0 : info.getConsumerCount();
    }
}

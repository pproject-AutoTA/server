package com.autota.server.domain.admin.service;

import com.autota.server.domain.admin.dto.JudgeFailuresResponse;
import com.autota.server.domain.admin.dto.StatusResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
public class AdminService {
    private static final String JUDGE_QUEUE = "judge.queue";
    private static final String LINT_QUEUE = "lint.queue";
    private static final String RESULT_QUEUE = "result.queue";

    private final AmqpAdmin amqpAdmin;

    public JudgeFailuresResponse getJudgeFailures(int page, int size) {
        // TODO(submission): submission 도메인이 머지되면 그 서비스에서 judge_failures를 failed_at 최신순으로 읽어 채운다.
        return new JudgeFailuresResponse(List.of(), page, size, 0);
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

        // TODO(submission): submission 도메인이 머지되면 그 서비스에서 오늘 judged_at 건수와
        //  최근 1시간 judged_at - submitted_at 평균을 읽어 채운다.
        return new StatusResponse(queues, workers, 0, null);
    }

    private StatusResponse.Queue toQueue(String name, QueueInformation info) {
        return new StatusResponse.Queue(name, info == null ? 0 : (int) info.getMessageCount(), null);
    }

    private int consumers(QueueInformation info) {
        return info == null ? 0 : info.getConsumerCount();
    }
}

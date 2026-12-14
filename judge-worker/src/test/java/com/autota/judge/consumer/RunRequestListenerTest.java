package com.autota.judge.consumer;

import com.autota.judge.Fixtures;
import com.autota.judge.judge.ResultAssembler;
import com.autota.judge.message.JudgeRequest.Testcase;
import com.autota.judge.message.JudgeResult.ErrorCode;
import com.autota.judge.message.JudgeResult.Status;
import com.autota.judge.message.RunRequest;
import com.autota.judge.message.RunResult;
import com.autota.judge.message.RunStarted;
import com.autota.judge.message.Verdict;
import com.autota.judge.publisher.ResultPublisher;
import com.autota.judge.runner.JudgeRunner;
import com.autota.judge.runner.RunOutput;
import com.autota.judge.runner.RunnerException;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RunRequestListenerTest {

    private static final long TAG = 9L;
    private static final String RE_LINE = "{\"no\": 1, \"verdict\": \"RE\", \"cpuTimeMs\": 20, \"memoryKb\": 14000, "
            + "\"actualOutput\": \"\", \"stderr\": \"NameError: name 'c' is not defined\\n\"}";

    private final JudgeRunner runner = mock(JudgeRunner.class);
    private final ResultPublisher publisher = mock(ResultPublisher.class);
    private final Channel channel = mock(Channel.class);
    private final RunnerGate gate = new RunnerGate();
    private final JudgeQueueProbe judgeQueue = mock(JudgeQueueProbe.class);
    private RunRequestListener listener;

    @BeforeEach
    void setUp() throws Exception {
        listener = new RunRequestListener(runner, new ResultAssembler(Fixtures.MAPPER), publisher, gate, judgeQueue,
                Fixtures.MAPPER, "worker-1", Duration.ofSeconds(60), Duration.ofMillis(10));
        waitingSubmissions(0);
    }

    private void waitingSubmissions(int... counts) {
        Boolean[] rest = new Boolean[counts.length - 1];
        for (int i = 1; i < counts.length; i++) {
            rest[i - 1] = counts[i] > 0;
        }
        when(judgeQueue.hasWaiting()).thenReturn(counts[0] > 0, rest);
    }

    private static RunRequest request(Instant requestedAt) {
        return new RunRequest(15L, 12L, "python3.12", "print(a + c)", 1000, 64,
                List.of(new Testcase(1, "1 2\n", "3\n")), requestedAt);
    }

    private static Message message(byte[] body) {
        MessageProperties properties = new MessageProperties();
        properties.setDeliveryTag(TAG);
        return new Message(body, properties);
    }

    private static Message fresh() {
        return message(Fixtures.json(request(Instant.now())));
    }

    private RunResult publishedResult() {
        ArgumentCaptor<RunResult> captor = ArgumentCaptor.forClass(RunResult.class);
        verify(publisher).runResult(captor.capture());
        return captor.getValue();
    }

    @Test
    void 실행이_끝나면_시작_결과_순으로_보내고_ack한다() throws Exception {
        Message message = fresh();
        when(runner.run(any(), any())).thenReturn(new RunOutput(0, false, List.of(RE_LINE), ""));

        listener.onMessage(message, channel);

        ArgumentCaptor<RunStarted> started = ArgumentCaptor.forClass(RunStarted.class);
        InOrder order = inOrder(publisher, runner, channel);
        order.verify(publisher).runStarted(started.capture());
        // 받은 본문을 그대로 컨테이너에 넘긴다.
        order.verify(runner).run(any(), eq(message.getBody()));
        order.verify(publisher).runResult(any());
        order.verify(channel).basicAck(TAG, false);

        assertThat(started.getValue().runId()).isEqualTo(15L);
        RunResult result = publishedResult();
        assertThat(result.status()).isEqualTo(Status.DONE);
        // 학생 코드가 죽어도 실행은 끝난 것이다. 표준 에러를 그대로 싣는다.
        assertThat(result.cases()).singleElement().satisfies(c -> {
            assertThat(c.verdict()).isEqualTo(Verdict.RE);
            assertThat(c.stderr()).contains("NameError");
        });
        assertThat(gate.tryEnter()).as("자리를 돌려놓았다").isTrue();
    }

    @Test
    void 실행이_실패하면_다시_하지_않고_FAILED를_보낸다() throws Exception {
        when(runner.run(any(), any()))
                .thenThrow(RunnerException.retryable(ErrorCode.SCHEDULE_TIMEOUT, "Job이 시작하지 못했다"));

        listener.onMessage(fresh(), channel);

        RunResult result = publishedResult();
        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.error().code()).isEqualTo(ErrorCode.SCHEDULE_TIMEOUT);
        assertThat(result.cases()).isNull();
        verify(channel).basicAck(TAG, false);
        verify(channel, never()).basicReject(TAG, true);
        assertThat(gate.tryEnter()).isTrue();
    }

    @Test
    void 결과를_보내지_못해도_다시_실행하지_않는다() throws Exception {
        when(runner.run(any(), any())).thenReturn(new RunOutput(0, false, List.of(RE_LINE), ""));
        doThrow(new AmqpException("브로커가 확인하지 않았다")).when(publisher).runResult(any());

        listener.onMessage(fresh(), channel);

        verify(channel).basicAck(TAG, false);
        assertThat(gate.tryEnter()).isTrue();
    }

    @Test
    void 오래된_요청은_실행하지_않고_버린다() throws Exception {
        Message stale = message(Fixtures.json(request(Instant.now().minusSeconds(61))));

        listener.onMessage(stale, channel);

        verify(channel).basicAck(TAG, false);
        verifyNoInteractions(runner, publisher);
    }

    @Test
    void 기다리는_제출이_있으면_없어질_때까지_양보한다() throws Exception {
        waitingSubmissions(2, 1, 0);
        when(runner.run(any(), any())).thenReturn(new RunOutput(0, false, List.of(RE_LINE), ""));

        listener.onMessage(fresh(), channel);

        verify(judgeQueue, times(3)).hasWaiting();
        assertThat(publishedResult().status()).isEqualTo(Status.DONE);
    }

    @Test
    void 채점_중이면_끝날_때까지_기다리다_오래되면_버린다() throws Exception {
        gate.enter();
        listener = new RunRequestListener(runner, new ResultAssembler(Fixtures.MAPPER), publisher, gate, judgeQueue,
                Fixtures.MAPPER, "worker-1", Duration.ofMillis(200), Duration.ofMillis(10));

        listener.onMessage(fresh(), channel);

        verify(channel).basicAck(TAG, false);
        verifyNoInteractions(runner, publisher);
    }

    @Test
    void 읽을_수_없는_본문은_버린다() throws Exception {
        listener.onMessage(message("{not json".getBytes(StandardCharsets.UTF_8)), channel);

        verify(channel).basicReject(TAG, false);
        verifyNoInteractions(runner, publisher);
    }

    @Test
    void 계약을_어긴_요청은_버린다() throws Exception {
        RunRequest noCases = new RunRequest(15L, 12L, "python3.12", "print()", 1000, 64, List.of(), Instant.now());

        listener.onMessage(message(Fixtures.json(noCases)), channel);

        verify(channel).basicReject(TAG, false);
        verifyNoInteractions(runner, publisher);
    }
}

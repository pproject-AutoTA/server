package com.autota.judge.consumer;

import com.autota.judge.Fixtures;
import com.autota.judge.judge.ResultAssembler;
import com.autota.judge.message.JudgeRequest;
import com.autota.judge.message.JudgeResult;
import com.autota.judge.message.JudgeResult.ErrorCode;
import com.autota.judge.message.JudgeResult.Status;
import com.autota.judge.message.JudgeStarted;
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
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JudgeRequestListenerTest {

    private static final long TAG = 7L;
    private static final String AC_LINE = "{\"no\": 1, \"verdict\": \"AC\", \"cpuTimeMs\": 20, \"memoryKb\": 14000, \"actualOutput\": \"\"}";

    private final JudgeRunner runner = mock(JudgeRunner.class);
    private final ResultPublisher publisher = mock(ResultPublisher.class);
    private final Channel channel = mock(Channel.class);
    private final JudgeRequest request = Fixtures.request(1);
    private JudgeRequestListener listener;

    @BeforeEach
    void setUp() {
        listener = new JudgeRequestListener(runner, new ResultAssembler(Fixtures.MAPPER), publisher,
                new RunnerGate(), Fixtures.MAPPER, "worker-1");
    }

    private Message message(byte[] body, Long deliveryCount, boolean redelivered) {
        MessageProperties properties = new MessageProperties();
        properties.setDeliveryTag(TAG);
        properties.setRedelivered(redelivered);
        if (deliveryCount != null) {
            properties.setHeader(JudgeRequestListener.DELIVERY_COUNT_HEADER, deliveryCount);
        }
        return new Message(body, properties);
    }

    private Message firstDelivery() {
        return message(Fixtures.json(request), null, false);
    }

    private JudgeResult publishedResult() {
        ArgumentCaptor<JudgeResult> captor = ArgumentCaptor.forClass(JudgeResult.class);
        verify(publisher).result(captor.capture());
        return captor.getValue();
    }

    @Test
    void 채점이_끝나면_시작_결과_순으로_보내고_ack한다() throws Exception {
        Instant before = Instant.now().minusSeconds(1);
        Message message = firstDelivery();
        when(runner.run(any(), any())).thenReturn(new RunOutput(0, false, List.of(AC_LINE), ""));

        listener.onMessage(message, channel);

        ArgumentCaptor<JudgeStarted> started = ArgumentCaptor.forClass(JudgeStarted.class);
        InOrder order = inOrder(publisher, runner, channel);
        order.verify(publisher).started(started.capture());
        // 받은 본문을 그대로 컨테이너에 넘긴다.
        order.verify(runner).run(request, message.getBody());
        order.verify(publisher).result(any());
        order.verify(channel).basicAck(TAG, false);

        JudgeStarted sent = started.getValue();
        assertThat(sent.submissionId()).isEqualTo(342L);
        assertThat(sent.attempt()).isEqualTo(1);
        assertThat(sent.workerId()).isEqualTo("worker-1");
        // 시각은 초 단위까지만 싣는다.
        assertThat(sent.startedAt().getNano()).isZero();
        assertThat(sent.startedAt()).isBetween(before, Instant.now());
        JudgeResult result = publishedResult();
        assertThat(result.status()).isEqualTo(Status.DONE);
        assertThat(result.verdict()).isEqualTo(Verdict.AC);
        assertThat(result.attempt()).isEqualTo(1);
        assertThat(result.error()).isNull();
    }

    @Test
    void pytest_채점의_변조_의심을_결과에_싣는다() throws Exception {
        when(runner.run(any(), any())).thenReturn(
                new RunOutput(0, false, List.of(AC_LINE, "{\"tamperSuspected\": true}"), ""));

        listener.onMessage(message(Fixtures.json(Fixtures.pytestRequest(1)), null, false), channel);

        assertThat(publishedResult().tamperSuspected()).isTrue();
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void 학생_코드가_실패해도_DONE이다() throws Exception {
        String reLine = AC_LINE.replace("AC", "RE");
        when(runner.run(any(), any())).thenReturn(new RunOutput(0, false, List.of(reLine), ""));

        listener.onMessage(firstDelivery(), channel);

        assertThat(publishedResult().status()).isEqualTo(Status.DONE);
        assertThat(publishedResult().verdict()).isEqualTo(Verdict.RE);
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void 읽을_수_없는_본문은_dead_letter로_보낸다() throws Exception {
        listener.onMessage(message("{not json".getBytes(StandardCharsets.UTF_8), null, false), channel);

        verify(channel).basicReject(TAG, false);
        verifyNoInteractions(runner, publisher);
    }

    @Test
    void 계약을_어긴_요청은_dead_letter로_보낸다() throws Exception {
        JudgeRequest noCases = Fixtures.request("print()", 1000, 64, List.of());

        listener.onMessage(message(Fixtures.json(noCases), null, false), channel);

        verify(channel).basicReject(TAG, false);
        verifyNoInteractions(runner, publisher);
    }

    @Test
    void 모르는_필드는_무시한다() throws Exception {
        String body = new String(Fixtures.json(request), StandardCharsets.UTF_8)
                .replaceFirst("\\{", "{\"addedLater\": {\"x\": 1}, ");
        when(runner.run(any(), any())).thenReturn(new RunOutput(0, false, List.of(AC_LINE), ""));

        listener.onMessage(message(body.getBytes(StandardCharsets.UTF_8), null, false), channel);

        verify(channel).basicAck(TAG, false);
    }

    @Test
    void 채점_실패는_네_번째_시도_전까지_reject로_돌려보낸다() throws Exception {
        when(runner.run(any(), any())).thenThrow(RunnerException.retryable(ErrorCode.RUNNER_ERROR, "docker 응답 없음"));

        listener.onMessage(message(Fixtures.json(request), 2L, true), channel);

        // nack가 아니라 reject여야 delivery-count가 오른다.
        verify(channel).basicReject(TAG, true);
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
        verify(publisher, never()).result(any());
    }

    @Test
    void 네_번째_시도도_실패하면_FAILED를_보내고_ack한다() throws Exception {
        when(runner.run(any(), any())).thenThrow(RunnerException.retryable(ErrorCode.IMAGE_NOT_FOUND, "채점 이미지가 없다"));

        listener.onMessage(message(Fixtures.json(request), 3L, true), channel);

        JudgeResult result = publishedResult();
        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.attempt()).isEqualTo(4);
        assertThat(result.error()).isEqualTo(new JudgeResult.Error(ErrorCode.IMAGE_NOT_FOUND, "채점 이미지가 없다"));
        assertThat(result.verdict()).isNull();
        assertThat(result.cases()).isNull();
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void 다시_해도_같은_실패는_첫_시도에_FAILED를_보낸다() throws Exception {
        when(runner.run(any(), any())).thenReturn(
                new RunOutput(2, false, List.of(), "요청 형식 오류"));

        listener.onMessage(firstDelivery(), channel);

        assertThat(publishedResult().status()).isEqualTo(Status.FAILED);
        assertThat(publishedResult().attempt()).isEqualTo(1);
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void 예상하지_못한_예외도_재시도하고_마지막에는_INTERNAL로_보낸다() throws Exception {
        when(runner.run(any(), any())).thenThrow(new IllegalStateException("boom"));

        listener.onMessage(firstDelivery(), channel);
        verify(channel).basicReject(TAG, true);

        listener.onMessage(message(Fixtures.json(request), 3L, true), channel);
        assertThat(publishedResult().error().code()).isEqualTo(ErrorCode.INTERNAL);
    }

    @Test
    void 결과를_보내지_못하면_ack하지_않고_돌려보낸다() throws Exception {
        when(runner.run(any(), any())).thenReturn(new RunOutput(0, false, List.of(AC_LINE), ""));
        doThrow(new AmqpException("확인 없음")).when(publisher).result(any());

        listener.onMessage(firstDelivery(), channel);

        verify(channel).basicReject(TAG, true);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
    }

    @Test
    void 시도_횟수는_delivery_count에_1을_더한다() {
        assertThat(JudgeRequestListener.attempt(message(new byte[0], null, false).getMessageProperties())).isEqualTo(1);
        assertThat(JudgeRequestListener.attempt(message(new byte[0], 0L, false).getMessageProperties())).isEqualTo(1);
        assertThat(JudgeRequestListener.attempt(message(new byte[0], 1L, true).getMessageProperties())).isEqualTo(2);
        assertThat(JudgeRequestListener.attempt(message(new byte[0], 3L, true).getMessageProperties())).isEqualTo(4);
        // 한도를 넘는 값이 와도 계약의 최댓값을 넘기지 않는다.
        assertThat(JudgeRequestListener.attempt(message(new byte[0], 9L, true).getMessageProperties())).isEqualTo(4);
    }

    @Test
    void 헤더_없이_재전달되면_마지막_시도로_본다() throws Exception {
        when(runner.run(any(), any())).thenThrow(RunnerException.retryable(ErrorCode.RUNNER_ERROR, "실패"));

        listener.onMessage(message(Fixtures.json(request), null, true), channel);

        assertThat(publishedResult().status()).isEqualTo(Status.FAILED);
        assertThat(publishedResult().attempt()).isEqualTo(4);
        verify(channel).basicAck(TAG, false);
    }
}

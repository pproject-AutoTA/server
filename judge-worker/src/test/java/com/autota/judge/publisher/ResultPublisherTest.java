package com.autota.judge.publisher;

import com.autota.judge.Fixtures;
import com.autota.judge.message.JudgeResult;
import com.autota.judge.message.JudgeStarted;
import com.autota.judge.message.RunResult;
import com.autota.judge.message.RunStarted;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class ResultPublisherTest {

    private static final JudgeStarted STARTED = new JudgeStarted(342, 1, "worker-1", Instant.parse("2026-11-20T06:08:04Z"));

    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
    private final ResultPublisher publisher = new ResultPublisher(rabbitTemplate, Fixtures.MAPPER, Duration.ofMillis(200));

    /** 브로커의 응답을 흉내 낸다. 보낸 메시지의 CorrelationData를 받아 채운다. */
    private void brokerAnswers(Consumer<CorrelationData> answer) {
        doAnswer(invocation -> {
            answer.accept(invocation.getArgument(3));
            return null;
        }).when(rabbitTemplate).send(any(), any(), any(Message.class), any(CorrelationData.class));
    }

    @Test
    void 브로커가_확인하면_돌아온다() {
        brokerAnswers(correlation -> correlation.getFuture().complete(new CorrelationData.Confirm(true, null)));

        assertThatCode(() -> publisher.started(STARTED)).doesNotThrowAnyException();

        ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate).send(eq(""), eq("result.queue"), sent.capture(), any(CorrelationData.class));
        assertThat(sent.getValue().getMessageProperties().getType()).isEqualTo("JudgeStarted");
        assertThat(sent.getValue().getMessageProperties().getDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(sent.getValue().getMessageProperties().getMessageId()).isNotBlank();
    }

    @Test
    void 큐가_없어_반송되면_실패다() {
        // 브로커는 라우팅하지 못한 메시지도 받았다고 확인한다. 반송을 봐야 안다.
        brokerAnswers(correlation -> {
            correlation.setReturned(new ReturnedMessage(new Message(new byte[0]), 312, "NO_ROUTE", "", "result.queue"));
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
        });

        assertThatThrownBy(() -> publisher.started(STARTED))
                .isInstanceOf(AmqpException.class).hasMessageContaining("NO_ROUTE");
    }

    @Test
    void 브로커가_거절하면_실패다() {
        brokerAnswers(correlation -> correlation.getFuture().complete(new CorrelationData.Confirm(false, "overflow")));

        assertThatThrownBy(() -> publisher.started(STARTED))
                .isInstanceOf(AmqpException.class).hasMessageContaining("overflow");
    }

    @Test
    void 확인이_오지_않으면_실패다() {
        brokerAnswers(correlation -> {
        });

        assertThatThrownBy(() -> publisher.started(STARTED)).isInstanceOf(AmqpException.class);
    }

    @Test
    void 코드_실행의_시작과_결과는_run_result_queue로_보낸다() {
        brokerAnswers(correlation -> correlation.getFuture().complete(new CorrelationData.Confirm(true, null)));

        publisher.runStarted(new RunStarted(15, "worker-1", Instant.parse("2026-11-20T06:08:04Z")));
        publisher.runResult(RunResult.failed(15, "worker-1", Instant.parse("2026-11-20T06:08:05Z"),
                JudgeResult.ErrorCode.INTERNAL, "x"));

        ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate, times(2)).send(eq(""), eq("run.result.queue"), sent.capture(), any(CorrelationData.class));
        assertThat(sent.getAllValues()).extracting(m -> m.getMessageProperties().getType())
                .containsExactly("RunStarted", "RunResult");
    }
}

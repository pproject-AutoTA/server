package com.autota.judge.runner;

import com.autota.judge.Fixtures;
import com.autota.judge.message.JudgeRequest.Testcase;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RunLimitsTest {

    @Test
    void pytest는_변조를_확인하는_실행_한_번을_더_기다린다() {
        List<Testcase> two = List.of(new Testcase(1, "", ""), new Testcase(2, "", ""));
        Duration margin = Duration.ofSeconds(30);

        assertThat(RunLimits.timeout(Fixtures.request("", 2000, 128, two), margin)).isEqualTo(Duration.ofSeconds(46));
        assertThat(RunLimits.timeout(Fixtures.pytestRequest(1, 2), margin)).isEqualTo(Duration.ofSeconds(54));
    }
}

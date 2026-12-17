package com.autota.judge.judge;

import com.autota.judge.Fixtures;
import com.autota.judge.judge.ResultAssembler.Judgement;
import com.autota.judge.message.CaseResult;
import com.autota.judge.message.JudgeResult.ErrorCode;
import com.autota.judge.message.Verdict;
import com.autota.judge.runner.RunOutput;
import com.autota.judge.runner.RunnerException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class ResultAssemblerTest {

    private final ResultAssembler assembler = new ResultAssembler(Fixtures.MAPPER);

    private static String line(int no, String verdict) {
        return "{\"no\": %d, \"verdict\": \"%s\", \"cpuTimeMs\": 20, \"memoryKb\": 14000, \"actualOutput\": \"x\\n\"}"
                .formatted(no, verdict);
    }

    private static RunOutput exited(int exitCode, String... lines) {
        return new RunOutput(exitCode, false, List.of(lines), "");
    }

    @Test
    void 모두_AC면_제출도_AC다() throws Exception {
        Judgement result = assembler.assemble(Fixtures.request(1, 2), exited(0, line(1, "AC"), line(2, "AC")));

        assertThat(result.verdict()).isEqualTo(Verdict.AC);
        assertThat(result.cases()).extracting(CaseResult::verdict).containsExactly(Verdict.AC, Verdict.AC);
        assertThat(result.cases().getFirst().cpuTimeMs()).isEqualTo(20);
        assertThat(result.cases().getFirst().actualOutput()).isEqualTo("x\n");
    }

    @Test
    void 처음_실패한_케이스의_판정이_제출_판정이다() throws Exception {
        Judgement result = assembler.assemble(Fixtures.request(1, 2, 3),
                exited(0, line(1, "AC"), line(2, "TLE"), line(3, "WA")));

        assertThat(result.verdict()).isEqualTo(Verdict.TLE);
    }

    @Test
    void 요청의_케이스_순서가_섞여_있어도_번호_오름차순으로_맞춘다() throws Exception {
        Judgement result = assembler.assemble(Fixtures.request(3, 1, 2),
                exited(0, line(1, "AC"), line(2, "WA"), line(3, "AC")));

        assertThat(result.verdict()).isEqualTo(Verdict.WA);
        assertThat(result.cases()).extracting(CaseResult::no).containsExactly(1, 2, 3);
    }

    @Test
    void 메모리_상한으로_죽으면_실행_중이던_케이스는_MLE_뒤는_SKIPPED다() throws Exception {
        RunOutput output = new RunOutput(137, true, List.of(line(1, "AC")), "");

        Judgement result = assembler.assemble(Fixtures.request(1, 2, 3, 4), output);

        assertThat(result.verdict()).isEqualTo(Verdict.MLE);
        assertThat(result.cases()).extracting(CaseResult::verdict)
                .containsExactly(Verdict.AC, Verdict.MLE, Verdict.SKIPPED, Verdict.SKIPPED);
        // 실행하지 못한 케이스에는 측정값과 출력을 넣지 않는다.
        assertThat(result.cases().subList(1, 4)).allSatisfy(skipped -> {
            assertThat(skipped.cpuTimeMs()).isNull();
            assertThat(skipped.memoryKb()).isNull();
            assertThat(skipped.actualOutput()).isNull();
        });
    }

    @Test
    void 다른_이유로_죽으면_실행_중이던_케이스는_RE다() throws Exception {
        Judgement result = assembler.assemble(Fixtures.request(1, 2), exited(137));

        assertThat(result.verdict()).isEqualTo(Verdict.RE);
        assertThat(result.cases()).extracting(CaseResult::verdict).containsExactly(Verdict.RE, Verdict.SKIPPED);
    }

    @Test
    void 결과를_다_쓰고_죽었으면_받은_결과를_그대로_쓴다() throws Exception {
        Judgement result = assembler.assemble(Fixtures.request(1, 2), exited(137, line(1, "AC"), line(2, "AC")));

        assertThat(result.verdict()).isEqualTo(Verdict.AC);
    }

    @Test
    void pytest는_마지막_줄에서_변조_의심을_읽는다() throws Exception {
        for (boolean suspected : List.of(true, false)) {
            Judgement result = assembler.assemble(Fixtures.pytestRequest(1, 2),
                    exited(0, line(1, "AC"), line(2, "WA"), "{\"tamperSuspected\": " + suspected + "}"));

            assertThat(result.verdict()).isEqualTo(Verdict.WA);
            assertThat(result.cases()).hasSize(2);
            assertThat(result.tamperSuspected()).isEqualTo(suspected);
        }
    }

    @Test
    void pytest_컨테이너가_도중에_죽으면_변조_의심은_모른다() throws Exception {
        Judgement inCase = assembler.assemble(Fixtures.pytestRequest(1, 2), exited(137, line(1, "AC")));
        Judgement inCheck = assembler.assemble(Fixtures.pytestRequest(1, 2),
                exited(137, line(1, "AC"), line(2, "AC")));

        assertThat(inCase.cases()).extracting(CaseResult::verdict).containsExactly(Verdict.AC, Verdict.RE);
        assertThat(inCase.tamperSuspected()).isNull();
        assertThat(inCheck.verdict()).isEqualTo(Verdict.AC);
        assertThat(inCheck.tamperSuspected()).isNull();
    }

    @Test
    void pytest_결과에_변조_확인_줄이_없거나_깨졌으면_채점_실패다() {
        for (String[] lines : List.of(
                new String[]{line(1, "AC")},
                new String[]{line(1, "AC"), line(2, "AC")},
                new String[]{line(1, "AC"), "{not json"})) {
            RunnerException e = catchThrowableOfType(RunnerException.class,
                    () -> assembler.assemble(Fixtures.pytestRequest(1), exited(0, lines)));
            assertThat(e.retryable()).isTrue();
        }
    }

    @Test
    void 요청_형식_오류는_재시도하지_않는다() {
        RunOutput output = new RunOutput(ResultAssembler.EXIT_BAD_REQUEST, false, List.of(), "요청 형식 오류: code는 문자열이어야 한다");

        RunnerException e = catchThrowableOfType(RunnerException.class,
                () -> assembler.assemble(Fixtures.request(1), output));

        assertThat(e.retryable()).isFalse();
        assertThat(e.code()).isEqualTo(ErrorCode.RUNNER_ERROR);
        assertThat(e.getMessage()).contains("code는 문자열");
    }

    @Test
    void 실행_스크립트_오류는_재시도한다() {
        RunOutput output = new RunOutput(ResultAssembler.EXIT_INTERNAL, false, List.of(), "Traceback ...");

        RunnerException e = catchThrowableOfType(RunnerException.class,
                () -> assembler.assemble(Fixtures.request(1), output));

        assertThat(e.retryable()).isTrue();
    }

    @Test
    void 정상_종료인데_결과가_모자라면_채점_실패다() {
        RunnerException e = catchThrowableOfType(RunnerException.class,
                () -> assembler.assemble(Fixtures.request(1, 2), exited(0, line(1, "AC"))));

        assertThat(e.retryable()).isTrue();
    }

    @Test
    void 줄이_깨졌거나_번호가_다르면_채점_실패다() {
        assertThat(catchThrowableOfType(RunnerException.class,
                () -> assembler.assemble(Fixtures.request(1), exited(0, "{not json")))).isNotNull();
        assertThat(catchThrowableOfType(RunnerException.class,
                () -> assembler.assemble(Fixtures.request(1), exited(0, line(2, "AC"))))).isNotNull();
        assertThat(catchThrowableOfType(RunnerException.class,
                () -> assembler.assemble(Fixtures.request(1), exited(0, line(1, "AC"), line(2, "AC"))))).isNotNull();
        assertThat(catchThrowableOfType(RunnerException.class,
                () -> assembler.assemble(Fixtures.request(1), exited(0, line(1, "PASS"))))).isNotNull();
    }
}

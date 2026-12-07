package com.autota.judge.message;

import com.autota.judge.Fixtures;
import com.autota.judge.message.JudgeResult.ErrorCode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 워커가 보내는 메시지가 contracts/의 스키마를 통과하는지, 계약의 예시를 읽을 수 있는지 본다. */
class ContractTest {

    private static final Path CONTRACTS = Path.of("..", "contracts");
    private static final Instant AT = Instant.parse("2026-11-20T06:08:04Z");

    private static Set<ValidationMessage> validate(String schemaFile, Object message) throws IOException {
        try (InputStream in = Files.newInputStream(CONTRACTS.resolve(schemaFile))) {
            JsonSchema schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(in);
            String json = new String(Fixtures.json(message), StandardCharsets.UTF_8);
            return schema.validate(new com.fasterxml.jackson.databind.ObjectMapper().readTree(json));
        }
    }

    @Test
    void JudgeStarted는_스키마를_통과한다() throws IOException {
        assertThat(validate("judge-started.schema.json", new JudgeStarted(342, 1, "worker-1", AT))).isEmpty();
    }

    @Test
    void DONE_결과는_스키마를_통과한다() throws IOException {
        List<CaseResult> cases = List.of(
                new CaseResult(1, Verdict.AC, 20, 14540, "YES\n"),
                CaseResult.withoutMeasure(2, Verdict.MLE),
                CaseResult.withoutMeasure(3, Verdict.SKIPPED));
        JudgeResult done = JudgeResult.done(342, 1, "worker-1", AT, Verdict.MLE, cases);

        assertThat(validate("judge-result.schema.json", done)).isEmpty();
        String json = new String(Fixtures.json(done), StandardCharsets.UTF_8);
        // DONE에는 error가 없어야 하고, 실행하지 못한 케이스에는 측정값이 없어야 한다.
        assertThat(json).doesNotContain("\"error\"").doesNotContain("null");
        assertThat(json).contains("\"judgedAt\":\"2026-11-20T06:08:04Z\"");
    }

    @Test
    void FAILED_결과는_스키마를_통과한다() throws IOException {
        JudgeResult failed = JudgeResult.failed(339, 4, "worker-1", AT, ErrorCode.IMAGE_NOT_FOUND, "x".repeat(5000));

        assertThat(validate("judge-result.schema.json", failed)).isEmpty();
        String json = new String(Fixtures.json(failed), StandardCharsets.UTF_8);
        assertThat(json).doesNotContain("\"verdict\"").doesNotContain("\"cases\"");
        assertThat(failed.error().message()).hasSize(2000);
    }

    @Test
    void 계약의_요청_예시를_읽는다() throws IOException {
        byte[] example = Files.readAllBytes(CONTRACTS.resolve("examples/judge-request.json"));

        JudgeRequest request = Fixtures.MAPPER.readValue(example, JudgeRequest.class);

        assertThat(request.violation()).isNull();
        assertThat(request.submissionId()).isEqualTo(342L);
        assertThat(request.caseNumbers()).containsExactly(1, 2, 3);
        assertThat(request.requestedAt()).isEqualTo(Instant.parse("2026-11-20T06:08:00Z"));
    }

    @Test
    void 계약의_결과_예시와_같은_모양으로_쓴다() throws IOException {
        // 예시를 읽어 다시 썼을 때 스키마를 통과하면 필드 이름과 값 표기가 맞는 것이다.
        for (String example : List.of("judge-result-done.json", "judge-result-failed.json")) {
            JudgeResult result = Fixtures.MAPPER.readValue(
                    Files.readAllBytes(CONTRACTS.resolve("examples").resolve(example)), JudgeResult.class);
            assertThat(validate("judge-result.schema.json", result)).as(example).isEmpty();
        }
    }
}

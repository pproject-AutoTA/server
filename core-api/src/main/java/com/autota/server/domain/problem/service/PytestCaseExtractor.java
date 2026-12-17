package com.autota.server.domain.problem.service;

import com.autota.server.global.common.ApiErrorResponse.FieldError;
import com.autota.server.global.exception.BusinessException;
import com.autota.server.global.exception.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * pytest 파일에서 채점 케이스가 될 테스트 함수 이름을 뽑는다(PROB-09).
 * 문제는 등록한 뒤 고칠 수 없으므로 문법 오류를 등록할 때 알려야 한다. Python 문법은 Python으로 읽는다.
 * 코드를 실행하지 않고 컴파일까지만 한다(resources/pytest_cases.py).
 */
@Component
public class PytestCaseExtractor {
    private static final int TIMEOUT_SECONDS = 5;

    private final List<String> pythonCommand;
    private final ObjectMapper objectMapper;
    /** jar 안의 스크립트를 꺼내 둔 파일. 인자로 넘기면 Windows에서 따옴표가 깨진다. */
    private final Path script;

    public PytestCaseExtractor(@Value("${pytest.python-command}") List<String> pythonCommand,
                               ObjectMapper objectMapper) {
        this.pythonCommand = pythonCommand;
        this.objectMapper = objectMapper;
        try {
            this.script = Files.createTempFile("pytest-cases", ".py");
            this.script.toFile().deleteOnExit();
            Files.write(this.script, new ClassPathResource("pytest_cases.py").getContentAsByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private record Output(List<String> names, Integer errorLine, String error) {
    }

    /**
     * 최상위 test_ 함수 이름을 정의 순서대로 돌려준다. 없으면 빈 목록.
     * 읽을 수 없는 코드이거나 이름이 겹치면 field를 가리키는 COMMON-400.
     */
    public List<String> extract(String field, String code) {
        Output output = run(code);
        if (output.error() != null) {
            throw invalid(field, output.errorLine() + "번째 줄 문법 오류: " + output.error());
        }
        if (output.names() == null) {
            throw invalid(field, "읽을 수 없는 코드입니다");
        }
        // 뒤에 정의한 함수가 앞의 것을 덮어써 케이스 하나가 사라진다.
        Set<String> seen = new HashSet<>();
        for (String name : output.names()) {
            if (!seen.add(name)) {
                throw invalid(field, "테스트 함수 이름이 겹칩니다: " + name);
            }
        }
        return output.names();
    }

    static BusinessException invalid(String field, String reason) {
        return new BusinessException(ErrorCode.INVALID_INPUT, List.of(new FieldError(field, null, reason)));
    }

    /** 파이프 대신 임시 파일로 주고받는다. 파이프가 차서 서로 기다리는 일이 없어야 제한 시간이 지켜진다. */
    private Output run(String code) {
        Path in = null;
        Path out = null;
        Process process = null;
        try {
            in = Files.createTempFile("pytest-cases", ".in");
            out = Files.createTempFile("pytest-cases", ".out");
            Files.writeString(in, code);
            List<String> command = new ArrayList<>(pythonCommand);
            command.addAll(List.of("-I", script.toString()));
            process = new ProcessBuilder(command)
                    .redirectInput(in.toFile())
                    .redirectOutput(out.toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new IllegalStateException("테스트 함수 추출이 끝나지 않았거나 실패했습니다");
            }
            return objectMapper.readValue(Files.readAllBytes(out), Output.class);
        } catch (CharacterCodingException e) {
            return new Output(null, null, null); // UTF-8로 쓸 수 없는 글자(짝 없는 서로게이트)
        } catch (IOException e) {
            throw new IllegalStateException("테스트 함수 추출을 실행하지 못했습니다: " + pythonCommand, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("테스트 함수 추출이 중단됐습니다", e);
        } finally {
            if (process != null) {
                process.destroyForcibly();
            }
            delete(in);
            delete(out);
        }
    }

    private static void delete(Path file) {
        try {
            if (file != null) {
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            file.toFile().deleteOnExit(); // 지우지 못해도 등록 결과는 바뀌지 않는다
        }
    }
}

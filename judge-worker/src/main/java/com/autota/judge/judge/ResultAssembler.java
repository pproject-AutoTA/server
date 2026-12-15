package com.autota.judge.judge;

import com.autota.judge.message.CaseResult;
import com.autota.judge.message.JudgeRequest;
import com.autota.judge.message.JudgeResult.ErrorCode;
import com.autota.judge.message.Verdict;
import com.autota.judge.runner.RunOutput;
import com.autota.judge.runner.RunnerException;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * 채점 컨테이너의 실행 결과를 제출 판정으로 바꾼다.
 * 케이스 판정은 컨테이너가 이미 했다. 여기서는 컨테이너가 도중에 죽은 경우를 메우고 제출 전체 판정을 정한다.
 * 규칙은 contracts/README.md "판정 규칙", 종료 코드의 뜻은 judge-image/README.md.
 */
@Component
public class ResultAssembler {

    /** 요청 형식 오류. 다시 해도 같다. */
    static final int EXIT_BAD_REQUEST = 2;
    /** 실행 스크립트 내부 오류. */
    static final int EXIT_INTERNAL = 3;

    private final ObjectMapper objectMapper;

    public ResultAssembler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** @param tamperSuspected pytest 채점의 변조 의심. 다른 채점이거나 확인 전에 컨테이너가 죽었으면 null. */
    public record Judgement(Verdict verdict, List<CaseResult> cases, Boolean tamperSuspected) {
    }

    private record TamperCheck(Boolean tamperSuspected) {
    }

    public Judgement assemble(JudgeRequest request, RunOutput output) throws RunnerException {
        if (output.exitCode() == EXIT_BAD_REQUEST) {
            throw RunnerException.permanent(ErrorCode.RUNNER_ERROR, "채점 컨테이너가 요청을 거부했다: " + output.stderr());
        }
        if (output.exitCode() == EXIT_INTERNAL) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "실행 스크립트 오류: " + output.stderr());
        }

        List<Integer> expected = request.caseNumbers();
        List<String> lines = output.stdoutLines();
        Boolean tamperSuspected = null;
        // pytest 채점은 케이스 줄 뒤에 변조 확인 한 줄이 더 온다(judge-image/README.md).
        if (request.pytest() && lines.size() == expected.size() + 1) {
            tamperSuspected = parseTamperCheck(lines.getLast());
            lines = lines.subList(0, expected.size());
        } else if (request.pytest() && output.exitCode() == 0) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR,
                    "정상 종료했는데 결과 줄 수가 다르다: " + lines.size() + "/" + (expected.size() + 1));
        }
        List<CaseResult> cases = new ArrayList<>(parse(lines, expected));

        if (cases.size() < expected.size()) {
            if (output.exitCode() == 0) {
                throw RunnerException.retryable(ErrorCode.RUNNER_ERROR,
                        "정상 종료했는데 결과가 모자란다: " + cases.size() + "/" + expected.size());
            }
            // 컨테이너가 도중에 죽었다. 실행 중이던 케이스는 종료 원인대로, 뒤는 실행하지 못한 것으로 둔다.
            Verdict cause = output.oomKilled() ? Verdict.MLE : Verdict.RE;
            cases.add(CaseResult.withoutMeasure(expected.get(cases.size()), cause));
            while (cases.size() < expected.size()) {
                cases.add(CaseResult.withoutMeasure(expected.get(cases.size()), Verdict.SKIPPED));
            }
        }
        return new Judgement(overall(cases), List.copyOf(cases), tamperSuspected);
    }

    private Boolean parseTamperCheck(String line) throws RunnerException {
        try {
            TamperCheck check = objectMapper.readValue(line, TamperCheck.class);
            if (check != null && check.tamperSuspected() != null) {
                return check.tamperSuspected();
            }
        } catch (JacksonException e) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "변조 확인 줄을 읽지 못했다", e);
        }
        throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "마지막 줄이 변조 확인 결과가 아니다");
    }

    /** 받은 줄을 케이스 결과로 읽는다. 요청의 케이스 번호 순서와 앞에서부터 맞아야 한다. */
    private List<CaseResult> parse(List<String> lines, List<Integer> expected) throws RunnerException {
        if (lines.size() > expected.size()) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR,
                    "결과가 케이스 수보다 많다: " + lines.size() + "/" + expected.size());
        }
        List<CaseResult> cases = new ArrayList<>(lines.size());
        for (int i = 0; i < lines.size(); i++) {
            CaseResult result;
            try {
                result = objectMapper.readValue(lines.get(i), CaseResult.class);
            } catch (JacksonException e) {
                throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "결과 " + (i + 1) + "번째 줄을 읽지 못했다", e);
            }
            if (result == null || result.verdict() == null || !expected.get(i).equals(result.no())) {
                throw RunnerException.retryable(ErrorCode.RUNNER_ERROR,
                        "결과 " + (i + 1) + "번째 줄이 케이스 " + expected.get(i) + "번의 결과가 아니다");
            }
            cases.add(result);
        }
        return cases;
    }

    /** 모두 AC면 AC, 아니면 처음 실패한 케이스의 판정. */
    private Verdict overall(List<CaseResult> cases) {
        for (CaseResult result : cases) {
            if (result.verdict() != Verdict.AC) {
                // SKIPPED가 처음 실패일 수는 없다(앞에서 죽었으므로). 그래도 그렇다면 RE로 둔다.
                return result.verdict() == Verdict.SKIPPED ? Verdict.RE : result.verdict();
            }
        }
        return Verdict.AC;
    }
}

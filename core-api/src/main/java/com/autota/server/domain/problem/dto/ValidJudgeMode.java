package com.autota.server.domain.problem.dto;

import com.autota.server.domain.problem.entity.JudgeMode;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;

/**
 * 채점 방식(judgeMode)에 맞는 필드가 왔는지 본다. 어긋난 필드마다 사유를 따로 남긴다.
 * 테스트 코드의 문법과 함수 수는 Python으로 읽어야 해서 서비스가 본다(PytestCaseExtractor).
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = ValidJudgeMode.Validator.class)
public @interface ValidJudgeMode {
    int MAX_TEST_CODE_BYTES = 65536;
    /** pytest가 뜨는 데만 CPU 시간 약 0.5초, 메모리 약 36MB가 든다(judge-image/README.md). */
    int PYTEST_MIN_TIME_LIMIT_MS = 2000;
    int PYTEST_MIN_MEMORY_LIMIT_MB = 128;

    String message() default "채점 방식에 맞지 않는 요청입니다";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<ValidJudgeMode, ProblemCreateRequest> {
        @Override
        public boolean isValid(ProblemCreateRequest request, ConstraintValidatorContext context) {
            context.disableDefaultConstraintViolation();
            boolean hasTestcases = request.testcases() != null && !request.testcases().isEmpty();
            if (request.judgeMode() == JudgeMode.STDIO) {
                return check(context, hasTestcases, "testcases", "테스트케이스는 1건 이상이어야 합니다")
                        & check(context, request.publicTestCode() == null, "publicTestCode",
                        "입출력 비교 문제에는 테스트 코드를 보낼 수 없습니다")
                        & check(context, request.hiddenTestCode() == null, "hiddenTestCode",
                        "입출력 비교 문제에는 테스트 코드를 보낼 수 없습니다");
            }
            return check(context, !hasTestcases, "testcases", "pytest 문제에는 테스트케이스를 보낼 수 없습니다")
                    & check(context, request.publicTestCode() != null || request.hiddenTestCode() != null,
                    "publicTestCode", "공개와 비공개 테스트 코드 중 하나 이상이 필요합니다")
                    & check(context, fits(request.publicTestCode()), "publicTestCode", "테스트 코드는 64KB 이하여야 합니다")
                    & check(context, fits(request.hiddenTestCode()), "hiddenTestCode", "테스트 코드는 64KB 이하여야 합니다")
                    & check(context, atLeast(request.timeLimitMs(), PYTEST_MIN_TIME_LIMIT_MS), "timeLimitMs",
                    "pytest 문제의 시간 제한은 2000ms 이상이어야 합니다")
                    & check(context, atLeast(request.memoryLimitMb(), PYTEST_MIN_MEMORY_LIMIT_MB), "memoryLimitMb",
                    "pytest 문제의 메모리 제한은 128MB 이상이어야 합니다");
        }

        private static boolean check(ConstraintValidatorContext context, boolean ok, String field, String reason) {
            if (!ok) {
                context.buildConstraintViolationWithTemplate(reason).addPropertyNode(field).addConstraintViolation();
            }
            return ok;
        }

        private static boolean fits(String code) {
            return code == null || code.getBytes(StandardCharsets.UTF_8).length <= MAX_TEST_CODE_BYTES;
        }

        private static boolean atLeast(Integer value, int min) {
            return value == null || value >= min; // 누락은 @NotNull이 잡는다
        }
    }
}

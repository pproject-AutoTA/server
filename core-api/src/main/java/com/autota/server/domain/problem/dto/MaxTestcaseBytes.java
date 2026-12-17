package com.autota.server.domain.problem.dto;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 테스트케이스 입력·기대 출력의 합계(UTF-8 바이트)를 8MB로 제한한다.
 * 채점 요청 메시지에 전부 실려 나가는데 RabbitMQ 메시지 상한이 16MiB라서다(contracts/README.md).
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = MaxTestcaseBytes.Validator.class)
public @interface MaxTestcaseBytes {
    int MAX_BYTES = 8 * 1024 * 1024;

    String message() default "테스트케이스 입력과 기대 출력의 합계는 8MB 이하여야 합니다";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<MaxTestcaseBytes, List<ProblemCreateRequest.Testcase>> {
        @Override
        public boolean isValid(List<ProblemCreateRequest.Testcase> testcases, ConstraintValidatorContext context) {
            if (testcases == null) {
                return true; // 누락은 @ValidJudgeMode가 잡는다
            }
            long total = 0;
            for (ProblemCreateRequest.Testcase t : testcases) {
                if (t == null) {
                    continue; // null 항목과 null 값은 @NotNull이 잡는다
                }
                total += bytes(t.input()) + bytes(t.expectedOutput());
            }
            return total <= MAX_BYTES;
        }

        private static int bytes(String s) {
            return s == null ? 0 : s.getBytes(StandardCharsets.UTF_8).length;
        }
    }
}

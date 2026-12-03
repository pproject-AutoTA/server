package com.autota.server.global.swagger;

import com.autota.server.global.config.SecurityConfig;
import com.autota.server.global.exception.ErrorCode;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springdoc.core.customizers.GlobalOperationCustomizer;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 컨트롤러에 일일이 적지 않아도 되는 내용을 Swagger 문서에 채운다. */
@Component
public class SwaggerCustomizer implements GlobalOperationCustomizer, GlobalOpenApiCustomizer {

    public static final String BEARER = "bearerAuth";

    private static final String JSON = "application/json";
    private static final String OK = "200";

    private static final List<PathPattern> PUBLIC_PATHS = Arrays.stream(SecurityConfig.PUBLIC_PATHS)
            .map(PathPatternParser.defaultInstance::parse)
            .toList();

    /** 성공 상태, 선언한 에러, 요청 본문이 있으면 검증 실패(400)를 붙인다. */
    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        ApiResponses responses = operation.getResponses();
        splitSummary(operation);

        ApiSuccess success = handlerMethod.getMethodAnnotation(ApiSuccess.class);
        if (success != null) {
            String status = String.valueOf(success.value().value());
            ApiResponse ok = responses.remove(OK);
            if (ok != null && !responses.containsKey(status)) {
                responses.addApiResponse(status, ok.description(success.value().getReasonPhrase()));
            }
        }

        if (operation.getRequestBody() != null) {
            addExample(responses, ErrorCode.INVALID_INPUT);
        }

        ApiException exception = handlerMethod.getMethodAnnotation(ApiException.class);
        if (exception != null) {
            for (ErrorCode code : exception.value()) {
                addExample(responses, code);
            }
        }
        return operation;
    }

    /** 공개 경로가 아닌 API에 자물쇠와 인증 에러(401, 403)를 붙인다. */
    @Override
    public void customise(OpenAPI openApi) {
        if (openApi.getPaths() == null) {
            return;
        }
        openApi.getPaths().forEach((path, item) -> {
            if (isPublic(path)) {
                return;
            }
            for (Operation operation : item.readOperations()) {
                operation.addSecurityItem(new SecurityRequirement().addList(BEARER));
                addExample(operation.getResponses(), ErrorCode.UNAUTHENTICATED);
                addExample(operation.getResponses(), ErrorCode.INVALID_TOKEN);
                addExample(operation.getResponses(), ErrorCode.EXPIRED_TOKEN);
                addExample(operation.getResponses(), ErrorCode.FORBIDDEN);
            }
        });
        openApi.getPaths().values().forEach(item -> item.readOperations().forEach(SwaggerCustomizer::sortResponses));
    }

    /**
     * 주석의 첫 문장은 제목으로, 나머지는 설명으로 나눈다.
     * 그대로 두면 제목에 마침표가 붙고 설명에 제목이 한 번 더 나온다.
     */
    private static void splitSummary(Operation operation) {
        String summary = operation.getSummary();
        String description = operation.getDescription();
        if (summary == null || description == null || !description.startsWith(summary)) {
            return;
        }
        String rest = description.substring(summary.length()).strip();
        operation.setSummary(summary.endsWith(".") ? summary.substring(0, summary.length() - 1) : summary);
        operation.setDescription(rest.isEmpty() ? null : rest);
    }

    /** 응답을 상태 코드 순서로 보여 준다. */
    private static void sortResponses(Operation operation) {
        ApiResponses sorted = new ApiResponses();
        operation.getResponses().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> sorted.addApiResponse(entry.getKey(), entry.getValue()));
        operation.setResponses(sorted);
    }

    private static boolean isPublic(String path) {
        PathContainer container = PathContainer.parsePath(path);
        return PUBLIC_PATHS.stream().anyMatch(pattern -> pattern.matches(container));
    }

    private static void addExample(ApiResponses responses, ErrorCode code) {
        String status = String.valueOf(code.getStatus().value());
        ApiResponse response = responses.get(status);
        if (response == null) {
            response = new ApiResponse().description(code.getStatus().getReasonPhrase());
            responses.addApiResponse(status, response);
        }
        if (response.getContent() == null) {
            response.setContent(new Content());
        }
        response.getContent()
                .computeIfAbsent(JSON, key -> new MediaType())
                .addExamples(code.getCode(), new Example().summary(code.getMessage()).value(body(code)));
    }

    /** ApiErrorResponse와 같은 모양. timestamp와 path는 자리만 채운다. */
    private static Map<String, Object> body(ErrorCode code) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("code", code.getCode());
        body.put("message", code.getMessage());
        body.put("data", null);
        body.put("timestamp", "2026-11-07T12:34:56.789");
        body.put("path", "/api/v1/...");
        body.put("errors", code == ErrorCode.INVALID_INPUT ? List.of(fieldError()) : null);
        return body;
    }

    private static Map<String, Object> fieldError() {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("field", "필드 이름");
        error.put("rejectedValue", null);
        error.put("reason", "검증 실패 사유");
        return error;
    }
}

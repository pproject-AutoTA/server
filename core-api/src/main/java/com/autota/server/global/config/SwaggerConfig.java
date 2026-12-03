package com.autota.server.global.config;

import com.autota.server.global.swagger.SwaggerCustomizer;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SwaggerConfig {

    @Bean
    public OpenAPI openAPI() {
        SecurityScheme bearer = new SecurityScheme()
                .type(SecurityScheme.Type.HTTP)
                .scheme("bearer")
                .bearerFormat("JWT")
                .description("로그인 응답의 accessToken");

        return new OpenAPI()
                .info(new Info()
                        .title("AutoTA API")
                        .version("v1")
                        .description("로그인으로 받은 토큰을 Authorize에 넣으면 나머지 API를 호출할 수 있다."))
                .components(new Components().addSecuritySchemes(SwaggerCustomizer.BEARER, bearer));
    }
}

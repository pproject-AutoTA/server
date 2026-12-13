package com.autota.server.domain.problem.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * 채점 환경(PROB-10). core-api는 채점 이미지를 들여다볼 수 없어서(접점은 큐뿐)
 * 설정값(application.yml의 judge-image)을 읽어 그대로 내려 준다.
 */
@ConfigurationProperties(prefix = "judge-image")
public record JudgePackagesResponse(
        @Schema(description = "채점 컨테이너의 Python 버전", example = "3.12")
        String pythonVersion,
        @Schema(description = "채점 컨테이너에 설치된 외부 패키지. 없으면 빈 배열")
        @DefaultValue
        List<Package> packages
) {
    @Schema(name = "JudgePackage")
    public record Package(
            @Schema(description = "import할 때 쓰는 이름", example = "numpy")
            String name,
            @Schema(description = "설치된 버전", example = "2.1.3")
            String version
    ) {
    }
}

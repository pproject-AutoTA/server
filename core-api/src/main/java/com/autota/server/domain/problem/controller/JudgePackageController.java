package com.autota.server.domain.problem.controller;

import com.autota.server.domain.problem.dto.JudgePackagesResponse;
import com.autota.server.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "문제")
@RestController
@RequiredArgsConstructor
@RequestMapping("api/v1")
@EnableConfigurationProperties(JudgePackagesResponse.class)
public class JudgePackageController {
    /** 설정값을 읽어 둔 응답. 실행 중에는 바뀌지 않는다. */
    private final JudgePackagesResponse judgePackages;

    /**
     * 채점 환경 패키지 조회. 채점 컨테이너의 Python 버전과 설치된 외부 패키지 목록이 나온다.
     * 학생 코드는 이 목록의 패키지만 import할 수 있다. 목록은 모든 문제에 같고, 정해지기 전에는 빈 배열이다.
     */
    @GetMapping("/judge-packages")
    public ApiResponse<JudgePackagesResponse> getJudgePackages() {
        return ApiResponse.ok(judgePackages);
    }
}

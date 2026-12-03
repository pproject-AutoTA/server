package com.autota.server.domain.auth.controller;

import com.autota.server.domain.auth.dto.LoginRequest;
import com.autota.server.domain.auth.dto.LoginResponse;
import com.autota.server.domain.auth.service.AuthService;
import com.autota.server.global.common.ApiResponse;
import com.autota.server.global.exception.ErrorCode;
import com.autota.server.global.swagger.ApiException;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "인증")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class AuthController {
    private final AuthService authService;

    /** 로그인. 응답의 accessToken을 Authorization 헤더에 Bearer로 넣어 다른 API를 호출한다. */
    @ApiException(ErrorCode.INVALID_CREDENTIALS)
    @PostMapping("/auth/login")
    public ApiResponse<LoginResponse> login(@Valid @RequestBody LoginRequest request){
        return ApiResponse.ok(
                authService.login(request.email(), request.password())
        );
    }
}

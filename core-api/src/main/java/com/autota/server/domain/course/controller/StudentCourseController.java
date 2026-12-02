package com.autota.server.domain.course.controller;

import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.course.dto.StudentCourseRequest;
import com.autota.server.domain.course.dto.StudentCourseResponse;
import com.autota.server.domain.course.service.StudentCourseService;
import com.autota.server.global.common.ApiResponse;
import com.autota.server.global.exception.ErrorCode;
import com.autota.server.global.swagger.ApiException;
import com.autota.server.global.swagger.ApiSuccess;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "수업")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class StudentCourseController {
    private final StudentCourseService studentCourseService;

    /** 수업 참여. 교수에게 받은 참여 코드를 넣는다. */
    @ApiSuccess(HttpStatus.CREATED)
    @ApiException({ErrorCode.JOIN_CODE_NOT_FOUND, ErrorCode.ALREADY_ENROLLED})
    @PostMapping("/enrollments")
    // TODO(course): @ResponseStatus와 안 쓰게 되는 import를 지운다. 201은 ApiResponse.created()를 보고 ApiResponseStatusAdvice가 맞춘다.
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<StudentCourseResponse> enrollCourse(@AuthenticationPrincipal AuthUser authUser,
                                                           @Valid @RequestBody StudentCourseRequest request) {
        return ApiResponse.created(studentCourseService.enrollCourse(authUser, request));
    }
}
